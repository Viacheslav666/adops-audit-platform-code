package ru.adops.app;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.function.Supplier;
import static ru.adops.app.LiveRunRepository.Claim;

/** A durable intent is authorization for one fresh operation only, never on replay. */
@Repository
class LiveAdmissionRepository {
    record Admission(boolean allowed,boolean newlyIssued,String reason,UUID intentId){}
    private record Existing(UUID id,String phase,String target,String key,UUID dnsId,int body){}
    private final JdbcTemplate db;private final TransactionTemplate tx;
    LiveAdmissionRepository(JdbcTemplate db,PlatformTransactionManager manager){this.db=db;tx=new TransactionTemplate(manager);tx.setTimeout(5);}
    Admission reserve(Claim c,String phase,String exactTarget,String key,UUID dnsId,int body){
        if(c==null||!List.of("DNS","DIAL").contains(phase)||exactTarget==null||!exactTarget.equals(c.targetUrl())||key==null||!key.matches("[A-Za-z0-9._:-]{16,128}")||("DNS".equals(phase)&&(dnsId!=null||body!=0))||("DIAL".equals(phase)&&(dnsId==null||body<0||body>1048576)))return deny("INVALID_REQUEST");
        try{return in(c,()->{
            fence(c);
            var prior=db.query("SELECT id,phase,target_url,operation_key,dns_intent_id,reserved_body_bytes FROM s2_live_intent WHERE workspace_id=? AND run_id=? AND (operation_key=? OR phase=?)",(r,n)->new Existing(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getString(4),r.getObject(5,UUID.class),r.getInt(6)),c.workspaceId(),c.runId(),key,phase);
            if(!prior.isEmpty()){
                Existing e=prior.getFirst();boolean same=prior.size()==1&&Objects.equals(e.phase(),phase)&&Objects.equals(e.target(),exactTarget)&&Objects.equals(e.key(),key)&&Objects.equals(e.dnsId(),dnsId)&&e.body()==body;
                return same?new Admission(false,false,"REPLAY_NOT_DISPATCHABLE",e.id()):deny("INTENT_CONFLICT_OR_BUDGET");
            }
            UUID id=UUID.randomUUID();db.update("""
                INSERT INTO s2_live_intent(workspace_id,project_id,run_id,job_id,attempt,id,consent_id,phase,target_url,operation_key,dns_intent_id,payload_sha256,reserved_dns_questions,reserved_http_requests,reserved_body_bytes)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,c.workspaceId(),c.projectId(),c.runId(),c.jobId(),c.attempt(),id,c.consentId(),phase,exactTarget,key,dnsId,"0".repeat(64),phase.equals("DNS")?2:0,phase.equals("DIAL")?1:0,body);
            return new Admission(true,true,"ACCEPTED",id);
        });}catch(DataAccessException e){return deny("ADMISSION_BLOCKED");}
    }
    boolean complete(Claim c,UUID id,String outcome,int actualDnsQuestions,int actualBodyBytes,String receiptSha256){
        if(c==null||id==null||!List.of("COMPLETE","UNAVAILABLE","UNKNOWN").contains(outcome))return false;
        boolean observed=outcome.equals("COMPLETE");if(observed&&(actualDnsQuestions<0||actualDnsQuestions>2||actualBodyBytes<0||actualBodyBytes>1048576||receiptSha256==null||!receiptSha256.matches("[0-9a-f]{64}")))return false;
        try{return in(c,()->{
            fence(c);if(count("SELECT count(*)::int FROM s2_live_intent WHERE workspace_id=? AND project_id=? AND run_id=? AND job_id=? AND attempt=? AND id=?",c.workspaceId(),c.projectId(),c.runId(),c.jobId(),c.attempt(),id)!=1)return false;
            if(count("SELECT count(*)::int FROM s2_live_intent_completion WHERE workspace_id=? AND intent_id=?",c.workspaceId(),id)>0)return false;
            db.update("INSERT INTO s2_live_intent_completion(workspace_id,project_id,run_id,intent_id,outcome,actual_dns_questions,actual_body_bytes,receipt_sha256) VALUES(?,?,?,?,?,?,?,?)",c.workspaceId(),c.projectId(),c.runId(),id,outcome,observed?actualDnsQuestions:null,observed?actualBodyBytes:null,observed?receiptSha256:null);return true;
        });}catch(DataAccessException e){return false;}
    }
    private void fence(Claim c){db.queryForObject("SELECT s2d_claim(?,?,?,?,?)",Object.class,c.workspaceId(),c.projectId(),c.runId(),c.jobId(),c.attempt());if(count("SELECT count(*)::int FROM s2_live_run WHERE workspace_id=? AND project_id=? AND id=? AND consent_id=? AND consent_sha256=? AND preview_id=? AND preview_sha256=? AND scope_sha256=?",c.workspaceId(),c.projectId(),c.runId(),c.consentId(),c.consentSha256(),c.previewId(),c.previewSha256(),c.scopeSha256())!=1)throw new IllegalArgumentException("Claim binding mismatch");}
    private int count(String sql,Object...args){return Objects.requireNonNull(db.queryForObject(sql,Integer.class,args));}
    private <T>T in(Claim c,Supplier<T> operation){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Live admission owns transaction");return Objects.requireNonNull(tx.execute(t->{db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,c.workspaceId().toString());db.queryForObject("SELECT set_config('adops.live_http_enabled','on',true)",String.class);db.queryForObject("SELECT set_config('lock_timeout','3000ms',true)",String.class);return operation.get();}));}
    private static Admission deny(String reason){return new Admission(false,false,reason,null);}
}
