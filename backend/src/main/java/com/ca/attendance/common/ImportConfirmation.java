package com.ca.attendance.common;

import com.ca.attendance.auth.AuthContext;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

/** One confirmation per preview. The receipt rolls back with the import and its audit. */
@Component
@Profile("web")
public class ImportConfirmation {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    public ImportConfirmation(JdbcTemplate jdbc,Clock clock) {
        this.jdbc=jdbc;
        this.clock=clock;
    }
    private String digest(String nonce,String target,MultipartFile file,Object state) {
        try {
            return WebRevisions.fingerprint(List.of(nonce,AuthContext.current().id(),target,
                    WebRevisions.fingerprint(file.getBytes()),state));
        } catch (IOException ex) { throw ApiException.badRequest("无法读取导入文件"); }
    }
    public String preview(String target,MultipartFile file,Object state) {
        String nonce=UUID.randomUUID().toString();
        return nonce+"."+digest(nonce,target,file,state);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void confirm(String token,String target,MultipartFile file,Object state) {
        if (token==null || token.length()!=101 || token.charAt(36)!='.')
            throw ApiException.conflict("请先校验导入文件");
        String id=token.substring(0,36);
        String hash=digest(id,target,file,state);
        if (!hash.equals(token.substring(37))) throw ApiException.conflict("文件或目标数据已变化，请重新校验");
        if (jdbc.update("""
                INSERT OR IGNORE INTO web_receipts(scope,request_id,fingerprint,result,created_at)
                VALUES('IMPORT_CONFIRM',?,?, 'true', ?)
                """,id,hash,clock.millis())!=1) throw ApiException.conflict("请勿重复提交导入");
    }
}
