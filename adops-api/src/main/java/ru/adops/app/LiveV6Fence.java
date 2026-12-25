package ru.adops.app;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.UUID;

/** Exact v6 admission before transaction-local GUC, never inferred from frontend policy or older descriptor. */
final class LiveV6Fence {
    private LiveV6Fence(){}
    static void enableForLaunch(JdbcTemplate db,LivePilotGate gate,UUID ws,UUID p,String actor){
        scoped(db,ws);
        if(gate==null||!gate.v6Available(ws,p,actor))throw new IllegalArgumentException("AI robots declaration launch denied");
        set(db);
    }
    static void enableForQueuedRun(JdbcTemplate db,LivePilotGate gate,UUID ws,UUID p,UUID run){
        scoped(db,ws);String actor=actualOwner(db,ws,p,run,false);
        if(gate==null||!gate.v6Available(ws,p,actor))throw new IllegalArgumentException("AI robots declaration claim denied");
        set(db);
    }
    static void enableForClaim(JdbcTemplate db,LivePilotGate gate,LiveAuditRepository.Claim c){
        if(!LiveV6Policy.REVISION.equals(c.quotaRevision()))return;
        scoped(db,c.workspaceId());String actor=actualOwner(db,c.workspaceId(),c.projectId(),c.runId(),true);
        if(gate==null||!(gate.controlledStage()?gate.v6BoundAvailable(c.workspaceId(),c.projectId(),c.runId()):gate.v6Available(c.workspaceId(),c.projectId(),actor)))
            throw new IllegalArgumentException("AI robots declaration claim denied");
        set(db);
    }
    private static String actualOwner(JdbcTemplate db,UUID ws,UUID p,UUID run,boolean active){
        var rows=db.queryForList("""
            SELECT r.created_by FROM s2_live_run r
            JOIN s2_live_preview v ON (v.workspace_id,v.project_id,v.id)=(r.workspace_id,r.project_id,r.preview_id)
            JOIN s1_member m ON (m.workspace_id,m.principal)=(r.workspace_id,r.created_by)
            WHERE r.workspace_id=? AND r.project_id=? AND r.id=? AND v.quota_revision=? AND r.status=? AND m.role='OWNER'
            """,String.class,ws,p,run,LiveV6Policy.REVISION,active?"RUNNING":"QUEUED");
        if(rows.size()!=1)throw new IllegalArgumentException("AI robots declaration owner unavailable");return rows.getFirst();
    }
    private static void scoped(JdbcTemplate db,UUID ws){
        if(!TransactionSynchronizationManager.isActualTransactionActive()||!ws.toString().equals(db.queryForObject("SELECT current_setting('adops.workspace_id',true)",String.class)))
            throw new IllegalStateException("AI robots declaration transaction unavailable");
    }
    private static void set(JdbcTemplate db){db.queryForObject("SELECT set_config('adops.live_v6_enabled','on',true)",String.class);}
}
