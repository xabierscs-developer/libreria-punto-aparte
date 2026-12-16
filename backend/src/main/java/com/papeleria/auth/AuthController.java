package com.papeleria.auth;

import static com.papeleria.auth.AuthModels.*;
import com.papeleria.contract.api.AuthApi;
import com.papeleria.contract.api.UsersApi;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AuthController implements AuthApi, UsersApi {
  private final AuthService auth;
  private final HttpServletRequest request;
  private final HttpServletResponse response;
  public AuthController(AuthService auth,HttpServletRequest request,HttpServletResponse response) { this.auth=auth;this.request=request;this.response=response; }
  private Session current() { return (Session)request.getAttribute("auth.session"); }
  private String id() { return current().user().id(); }
  public static String token(HttpServletRequest request,String cookieName) {
    if(request.getCookies()!=null) for(var c:request.getCookies()) if(c.getName().equals(cookieName)) return c.getValue();
    return null;
  }
  private void cookie(String token,long seconds) {
    response.addHeader(HttpHeaders.SET_COOKIE,ResponseCookie.from(auth.cookieName(),token).httpOnly(true)
        .secure(request.isSecure()).sameSite("Strict").path("/").maxAge(Duration.ofSeconds(seconds)).build().toString());
  }
  private ResponseEntity<Session> issued(AuthService.Issued issued) { cookie(issued.token(),issued.seconds());return ResponseEntity.ok(issued.session()); }
  @Override public ResponseEntity<Session> login(LoginInput input) { auth.logout(token(request,auth.cookieName()));return issued(auth.login(input,request.getRemoteAddr())); }
  @Override public ResponseEntity<Session> getSession() { return ResponseEntity.ok(current()); }
  @Override public ResponseEntity<Void> logout() { auth.logout(token(request,auth.cookieName()));cookie("",0);return ResponseEntity.noContent().build(); }
  @Override public ResponseEntity<Session> changePassword(PasswordInput input) { return issued(auth.change(id(),input,request.getRemoteAddr())); }
  @Override public ResponseEntity<RecoveryCodes> generateRecoveryCodes(ConfirmPassword input) { return ResponseEntity.ok(auth.codes(id(),input.password(),request.getRemoteAddr())); }
  @Override public ResponseEntity<Void> recoverPassword(RecoveryInput input) { auth.recover(input,request.getRemoteAddr());cookie("",0);return ResponseEntity.noContent().build(); }
  @Override public ResponseEntity<List<Account>> listAccounts() { return ResponseEntity.ok(auth.list()); }
  @Override public ResponseEntity<Account> createAccount(AccountInput input) { return ResponseEntity.ok(auth.create(input,id())); }
  @Override public ResponseEntity<Account> updateAccount(UUID id,AccountUpdate input) { return ResponseEntity.ok(auth.update(id.toString(),input,id())); }
  @Override public ResponseEntity<Void> resetAccountPassword(UUID id,TemporaryPassword input) { auth.reset(id.toString(),input.password(),id());return ResponseEntity.noContent().build(); }
  @Override public ResponseEntity<Void> revokeAccountSessions(UUID id) { auth.revokeByAdmin(id.toString(),id());return ResponseEntity.noContent().build(); }
}
