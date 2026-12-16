package com.papeleria.auth;

import com.papeleria.common.BusinessException;
import javax.sql.DataSource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AuthThrottle {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate attempts;
  public AuthThrottle(JdbcTemplate jdbc,DataSource ds) {
    this.jdbc=jdbc;
    // Independent of the ledger's global write lock and committed even when authentication fails.
    attempts=new TransactionTemplate(new DataSourceTransactionManager(ds));
    attempts.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }
  public void check(String username,String ip) {
    boolean blocked=Boolean.TRUE.equals(attempts.execute(status->{
      long now=System.currentTimeMillis();
      jdbc.update("DELETE FROM auth_attempt WHERE expires_at < ?",now);
      for(String key:new String[]{"ip:"+ip,"user:"+username}) {
        String hash=AuthService.digest(key);
        jdbc.update("INSERT INTO auth_attempt(bucket_key,expires_at,attempts) VALUES (?,?,1) ON DUPLICATE KEY UPDATE attempts=attempts+1",hash,now+900_000);
        int count=jdbc.queryForObject("SELECT attempts FROM auth_attempt WHERE bucket_key=?",Integer.class,hash);
        if(count>(key.startsWith("user:")?10:30)) return true;
      }
      return false;
    }));
    if(blocked) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS,"TOO_MANY_ATTEMPTS","Demasiados intentos. Espera 15 minutos.");
  }
}
