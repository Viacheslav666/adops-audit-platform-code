package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.adops.domain.CatalogRule;
import ru.adops.domain.CatalogSnapshot;
import java.util.List;

@Repository
public class CatalogStore {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    public CatalogStore(JdbcTemplate db, ObjectMapper json) { this.db=db; this.json=json; }

    @Transactional
    public void importBaseline(CatalogSnapshot snapshot, String sha256) {
        // PostgreSQL serializes publication attempts; no file/HTTP operation in this transaction.
        db.execute("SELECT pg_advisory_xact_lock(18260421)");
        var matches=db.queryForList("SELECT source_sha256 FROM catalog_version WHERE version=?",String.class,snapshot.version());
        if (matches.isEmpty()) {
            db.update("INSERT INTO catalog_version(version,source_sha256,rule_count) VALUES (?, ?, ?)",snapshot.version(),sha256,snapshot.rules().size());
            int ordinal=0;
            for (var rule:snapshot.rules()) {
                db.update("INSERT INTO catalog_rule(version,rule_id,ordinal,mode,readiness,payload) VALUES(?,?,?,?,?,?::jsonb)",
                        snapshot.version(),rule.id(),++ordinal,rule.mode().name(),rule.readiness().name(),write(rule));
            }
        } else if (!matches.getFirst().equals(sha256)) {
            throw new IllegalStateException("Same immutable catalog version has a different source digest");
        }
        // Verify read-back, rather than silently accepting a preexisting partial/inconsistent import.
        if (!snapshot.equals(readCurrent())) throw new IllegalStateException("PostgreSQL catalog verification failed");
    }

    @Transactional(readOnly=true)
    public void verifyBaseline(CatalogSnapshot expected,String sha256){
        var matches=db.queryForList("SELECT source_sha256 FROM catalog_version WHERE version=?",String.class,expected.version());
        if(matches.size()!=1||!sha256.equals(matches.getFirst())||!expected.equals(readCurrent()))
            throw new IllegalStateException("PostgreSQL baseline catalog verification failed");
    }

    @Transactional(readOnly=true)
    public CatalogSnapshot readCurrent() {
        var version=CatalogSnapshot.BASELINE;
        Integer expected=db.queryForObject("SELECT rule_count FROM catalog_version WHERE version=?",Integer.class,version);
        List<CatalogRule> rules=db.query("SELECT payload::text FROM catalog_rule WHERE version=? ORDER BY ordinal",
                (rs,rowNum)->read(rs.getString(1)),version);
        if (expected==null || expected!=rules.size()) throw new IllegalStateException("Catalog incomplete");
        try { return new CatalogSnapshot(version,rules); } catch (IllegalArgumentException ex) { throw new IllegalStateException("Invalid stored catalog",ex); }
    }
    private String write(CatalogRule rule) {
        try { return json.writeValueAsString(rule); } catch (Exception e) { throw new IllegalStateException("Catalog encoding failed",e); }
    }
    private CatalogRule read(String payload) {
        try { return json.readValue(payload,CatalogRule.class); } catch (Exception e) { throw new IllegalStateException("Catalog decoding failed",e); }
    }
}

