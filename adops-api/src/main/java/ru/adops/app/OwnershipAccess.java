package ru.adops.app;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.UUID;

/** Internal helper: every ownership/preparation repository call must be inside scoped transaction. */
@Component
final class OwnershipAccess {
    private final JdbcTemplate db;
    OwnershipAccess(JdbcTemplate db){this.db=db;}
    void authorize(UUID workspace,UUID project,String principal,boolean write){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Scoped transaction required");
        db.queryForObject("SELECT set_config('adops.workspace_id',?,true)",String.class,workspace.toString());
        var roles=db.queryForList("SELECT role FROM s1_member WHERE workspace_id=? AND principal=?",String.class,workspace,principal);
        if(roles.isEmpty())throw PlanOnlyProblem.missing();
        if(db.queryForList("SELECT id FROM s1_project WHERE workspace_id=? AND id=?",UUID.class,workspace,project).isEmpty())throw PlanOnlyProblem.missing();
        if(write&&!"OWNER".equals(roles.getFirst()))throw PlanOnlyProblem.denied();
    }
}
