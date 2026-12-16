package com.papeleria.auth;

import static com.papeleria.auth.AuthModels.*;
import com.papeleria.audit.AuditService;
import com.papeleria.common.Actor;
import com.papeleria.common.BusinessException;
import com.papeleria.operator.OperatorService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
  public static final String COOKIE="papeleria_session";
  public static final Set<String> PERMISSIONS=Set.of("READ","WRITE","EXPORT","IMPORT","AUDIT","SETTINGS","USERS_MANAGE");
  private static final String SELECT="SELECT a.*, u.name FROM auth_account a JOIN users u ON u.id=a.operator_id ";
  @org.springframework.beans.factory.annotation.Value("${papeleria.session-cookie:papeleria_session}")
  private String cookieName;
  @jakarta.annotation.PostConstruct
  void validateCookieName() {
    if(!cookieName.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalStateException("Nombre de cookie de sesión no válido");
  }
  public String cookieName() { return cookieName; }
  private final JdbcTemplate jdbc;
  private final AuditService audit;
  private final OperatorService operators;
  private final AuthThrottle throttle;
  private final Argon2PasswordEncoder encoder=Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
  private final String dummyHash;
  private final SecureRandom random=new SecureRandom();
  public AuthService(JdbcTemplate jdbc, AuditService audit, OperatorService operators, AuthThrottle throttle) {
    this.jdbc=jdbc; this.audit=audit; this.operators=operators; this.throttle=throttle;
    dummyHash=encoder.encode(UUID.randomUUID().toString());
  }
  public record Stored(Account account, String operatorId, String hash, boolean recoveryNeeded) {}
  public record Issued(String token, Session session, long seconds) {}
  private Stored row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
    return new Stored(new Account(rs.getString("id"),rs.getString("username"),rs.getString("name"),
        rs.getBoolean("active"),rs.getString("role"),split(rs.getString("permissions")),rs.getBoolean("must_change")),
        rs.getString("operator_id"),rs.getString("password_hash"),rs.getBoolean("recovery_needed"));
  }
  private static List<String> split(String s) { return s.isBlank()? List.of():List.of(s.split(",")); }
  private Stored account(String id) { return jdbc.query(SELECT+"WHERE a.id=?",this::row,id).stream().findFirst().orElseThrow(()->BusinessException.notFound("Usuario")); }
  private Stored lock(String id) { return jdbc.query(SELECT+"WHERE a.id=? FOR UPDATE",this::row,id).stream().findFirst().orElseThrow(()->BusinessException.notFound("Usuario")); }
  public static String digest(String value) {
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
    catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
  }
  private String secret() { byte[] bytes=new byte[32];random.nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
  private static String username(String value) { return value.strip().toLowerCase(Locale.ROOT); }
  private BusinessException invalid() { return new BusinessException(HttpStatus.UNAUTHORIZED,"INVALID_CREDENTIALS","Usuario, contraseña o código no válidos"); }
  private void password(String password) {
    if(password==null || password.length()<12 || password.length()>256 || password.isBlank()) throw BusinessException.validation("La contraseña debe tener entre 12 y 256 caracteres");
  }
  private void verify(Stored a,String password) { if(!encoder.matches(password,a.hash())) throw invalid(); }
  private String permissions(String role,List<String> permissions) {
    if(!Set.of("ADMIN","OPERATOR","READER").contains(role) || permissions==null || !PERMISSIONS.containsAll(permissions)) throw BusinessException.validation("Rol o permisos no válidos");
    // Administrative capabilities are exclusive to administrators; all administrators can manage users.
    if(!role.equals("ADMIN") && permissions.contains("USERS_MANAGE")) throw BusinessException.validation("Solo el administrador puede gestionar usuarios");
    return String.join(",",new TreeSet<>(role.equals("ADMIN")?PERMISSIONS:permissions));
  }
  @Transactional
  public void bootstrap() {
    boolean initialized=jdbc.queryForObject("SELECT initialized FROM auth_bootstrap WHERE id=1 FOR UPDATE",Boolean.class);
    if(initialized) return;
    var operator=operators.identify("admin");
    jdbc.update("INSERT INTO auth_account(id,operator_id,username,password_hash,role,permissions) VALUES (?,?,?,?,?,?)",
        UUID.randomUUID().toString(),operator.id(),"admin",encoder.encode("abc123."),"ADMIN",permissions("ADMIN",List.of()));
    jdbc.update("UPDATE auth_bootstrap SET initialized=TRUE WHERE id=1");
  }
  @Transactional
  public Issued login(LoginInput input,String ip) {
    String name=username(input.username()); throttle.check(name,ip);
    var found=jdbc.query(SELECT+"WHERE a.username=? FOR UPDATE",this::row,name);
    String hash=found.isEmpty()?dummyHash:found.getFirst().hash();
    boolean matches=encoder.matches(input.password(),hash);
    if(found.isEmpty() || !matches || !found.getFirst().account().active()) throw invalid();
    var a=found.getFirst(); record("LOGIN",a,a); return issue(a);
  }
  private Issued issue(Stored a) {
    long seconds=a.account().mustChangePassword()?600:86400;
    var expiry=OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(seconds);
    String token=secret();
    jdbc.update("DELETE FROM auth_session WHERE expires_at < ?",System.currentTimeMillis());
    jdbc.update("INSERT INTO auth_session(token_hash,account_id,expires_at) VALUES (?,?,?)",digest(token),a.account().id(),expiry.toInstant().toEpochMilli());
    return new Issued(token,new Session(a.account(),expiry,a.recoveryNeeded()),seconds);
  }
  public Optional<Session> session(String token) {
    if(token==null || !token.matches("[A-Za-z0-9_-]{43}")) return Optional.empty();
    var rows=jdbc.query("SELECT account_id,expires_at FROM auth_session WHERE token_hash=? AND expires_at>?",
        (rs,n)->new Object[]{rs.getString(1),rs.getLong(2)},digest(token),System.currentTimeMillis());
    if(rows.isEmpty()) return Optional.empty();
    var a=account((String)rows.getFirst()[0]);
    if(!a.account().active()) return Optional.empty();
    return Optional.of(new Session(a.account(),OffsetDateTime.ofInstant(Instant.ofEpochMilli((Long)rows.getFirst()[1]),ZoneOffset.UTC),a.recoveryNeeded()));
  }
  public OperatorService.Operator operator(String accountId) { var a=account(accountId); return new OperatorService.Operator(a.operatorId(),a.account().name()); }
  public void logout(String token) { if(token!=null) jdbc.update("DELETE FROM auth_session WHERE token_hash=?",digest(token)); }
  @Transactional
  public Issued change(String id,PasswordInput input,String ip) {
    var a=lock(id); throttle.check(a.account().username(),ip); verify(a,input.currentPassword()); password(input.newPassword());
    if(encoder.matches(input.newPassword(),a.hash())) throw BusinessException.validation("La nueva contraseña debe ser diferente");
    jdbc.update("UPDATE auth_account SET password_hash=?,must_change=FALSE WHERE id=?",encoder.encode(input.newPassword()),id);
    revoke(id); record("PASSWORD_CHANGED",a,a); return issue(account(id));
  }
  @Transactional
  public RecoveryCodes codes(String id,String password,String ip) {
    var a=lock(id); throttle.check(a.account().username(),ip); verify(a,password);
    if(a.account().mustChangePassword()) throw new BusinessException(HttpStatus.FORBIDDEN,"PASSWORD_CHANGE_REQUIRED","Cambia primero la contraseña temporal");
    jdbc.update("DELETE FROM auth_recovery WHERE account_id=?",id);
    List<String> codes=new ArrayList<>();
    for(int i=0;i<8;i++) { String code=secret();codes.add(code);jdbc.update("INSERT INTO auth_recovery(code_hash,account_id) VALUES (?,?)",digest(code),id); }
    jdbc.update("UPDATE auth_account SET recovery_needed=FALSE WHERE id=?",id);
    record("RECOVERY_CODES_GENERATED",a,a);return new RecoveryCodes(codes);
  }
  @Transactional
  public void recover(RecoveryInput input,String ip) {
    String name=username(input.username());throttle.check(name,ip);password(input.newPassword());
    var found=jdbc.query(SELECT+"WHERE a.username=? FOR UPDATE",this::row,name);
    if(found.isEmpty() || !found.getFirst().account().active()) throw invalid();
    var a=found.getFirst();String id=a.account().id();
    int consumed=jdbc.update("DELETE FROM auth_recovery WHERE account_id=? AND code_hash=?",id,digest(input.code().strip()));
    if(consumed!=1) throw invalid();
    if(encoder.matches(input.newPassword(),a.hash())) throw BusinessException.validation("La nueva contraseña debe ser diferente");
    jdbc.update("UPDATE auth_account SET password_hash=?,must_change=FALSE WHERE id=?",encoder.encode(input.newPassword()),id);
    int remaining=jdbc.queryForObject("SELECT COUNT(*) FROM auth_recovery WHERE account_id=?",Integer.class,id);
    if(remaining==0) jdbc.update("UPDATE auth_account SET recovery_needed=TRUE WHERE id=?",id);
    revoke(id);record("PASSWORD_RECOVERED",a,a);
  }
  public List<Account> list() { return jdbc.query(SELECT+"ORDER BY a.username",this::row).stream().map(Stored::account).toList(); }
  @Transactional
  public Account create(AccountInput input,String actorId) {
    password(input.password());String perms=permissions(input.role(),input.permissions());
    String name=username(input.username());
    if(!jdbc.queryForList("SELECT id FROM auth_account WHERE username=?",name).isEmpty()) throw BusinessException.conflict("USERNAME_EXISTS","El usuario ya existe");
    var op=operators.identify(input.name());
    if(!jdbc.queryForList("SELECT id FROM auth_account WHERE operator_id=?",op.id()).isEmpty()) throw BusinessException.conflict("OPERATOR_ASSIGNED","Este nombre ya está vinculado a otra cuenta");
    String id=UUID.randomUUID().toString();
    jdbc.update("INSERT INTO auth_account(id,operator_id,username,password_hash,role,permissions) VALUES (?,?,?,?,?,?)",id,op.id(),name,encoder.encode(input.password()),input.role(),perms);
    var a=account(id);record("USER_CREATED",a,account(actorId));return a.account();
  }
  @Transactional
  public Account update(String id,AccountUpdate input,String actorId) {
    // Serialize administrative changes to protect the last active administrator, including concurrent requests.
    jdbc.queryForObject("SELECT initialized FROM auth_bootstrap WHERE id=1 FOR UPDATE",Boolean.class);
    var a=lock(id);String perms=permissions(input.role(),input.permissions());
    if(a.account().active() && a.account().role().equals("ADMIN") && (!input.active() || !input.role().equals("ADMIN"))) {
      int admins=jdbc.queryForObject("SELECT COUNT(*) FROM auth_account WHERE active=TRUE AND role='ADMIN'",Integer.class);
      if(admins<=1) throw BusinessException.conflict("LAST_ADMIN","Debe quedar un administrador activo");
    }
    String normalized=input.name().strip().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT);
    if(!jdbc.queryForList("SELECT id FROM users WHERE normalized_name=? AND id<>?",normalized,a.operatorId()).isEmpty()) throw BusinessException.conflict("NAME_EXISTS","El nombre ya existe");
    jdbc.update("UPDATE users SET name=?,normalized_name=? WHERE id=?",input.name().strip().replaceAll("\\s+"," "),normalized,a.operatorId());
    jdbc.update("UPDATE auth_account SET active=?,role=?,permissions=? WHERE id=?",input.active(),input.role(),perms,id);
    revoke(id);record("USER_UPDATED",account(id),account(actorId));return account(id).account();
  }
  @Transactional
  public void reset(String id,String password,String actorId) {
    password(password);var a=lock(id);
    if(encoder.matches(password,a.hash())) throw BusinessException.validation("La contraseña temporal debe ser diferente");
    jdbc.update("UPDATE auth_account SET password_hash=?,must_change=TRUE,recovery_needed=TRUE WHERE id=?",encoder.encode(password),id);
    jdbc.update("DELETE FROM auth_recovery WHERE account_id=?",id);revoke(id);record("PASSWORD_RESET",a,account(actorId));
  }
  public void revoke(String id) { jdbc.update("DELETE FROM auth_session WHERE account_id=?",id); }
  @Transactional
  public void revokeByAdmin(String id,String actorId) { var a=lock(id);revoke(id);record("SESSIONS_REVOKED",a,account(actorId)); }
  private void record(String action,Stored subject,Stored by) {
    audit.record(action,"auth_account",subject.account().id(),null,Map.of("username",subject.account().username()),new Actor("operator:"+by.operatorId(),by.account().name()));
  }
  @Transactional
  public String emergencyCode() {
    var a=jdbc.query(SELECT+"WHERE a.username='admin' FOR UPDATE",this::row).stream().findFirst().orElseThrow(()->BusinessException.notFound("admin"));
    String code=secret();jdbc.update("DELETE FROM auth_recovery WHERE account_id=?",a.account().id());
    jdbc.update("INSERT INTO auth_recovery(code_hash,account_id) VALUES (?,?)",digest(code),a.account().id());
    jdbc.update("UPDATE auth_account SET recovery_needed=TRUE WHERE id=?",a.account().id());
    revoke(a.account().id());record("EMERGENCY_RECOVERY",a,a);return code;
  }
}
