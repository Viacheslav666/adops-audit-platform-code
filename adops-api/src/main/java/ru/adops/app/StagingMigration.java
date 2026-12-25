package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.*;
import java.util.Objects;

/** Explicit one-shot migration role; no application web server, OIDC, or scheduled worker initialized. */
final class StagingMigration {
    private StagingMigration(){}
    static void run()throws Exception{
        String url=required("ADOPS_MIGRATOR_DB_URL");
        if(!url.matches("jdbc:postgresql://[A-Za-z0-9._-]+:[0-9]{1,5}/adops_staging"))throw new IllegalArgumentException("Dedicated staging database URL required");
        Path file=Path.of(required("ADOPS_MIGRATOR_PASSWORD_FILE"));
        if(!Files.isRegularFile(file)||Files.size(file)>4096)throw new IllegalArgumentException("Migration password file required");
        String password=Files.readString(file).replaceFirst("\\r?\\n$","");
        if(password.isBlank()||password.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Invalid migration credential");
        migrate(url,password,System.getenv().getOrDefault("ADOPS_CATALOG_PATH","/app/catalog/rules.json"));
    }
    static void migrate(String url,String password,String catalogPath)throws Exception{
        if(!url.matches("jdbc:postgresql://[A-Za-z0-9._-]+:[0-9]{1,5}/adops_staging")||password==null||password.isBlank()||password.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Dedicated migration configuration required");
        var ds=new DriverManagerDataSource(url,"adops_migrator",password);var db=new JdbcTemplate(ds);
        Boolean safe=db.queryForObject("""
            SELECT session_user='adops_migrator' AND current_user='adops_migrator' AND current_database()='adops_staging'
              AND NOT r.rolsuper AND NOT r.rolbypassrls AND NOT r.rolcreatedb AND NOT r.rolcreaterole AND NOT r.rolreplication
              AND pg_has_role(current_user,'adops_owner','MEMBER')
            FROM pg_roles r WHERE rolname=current_user
            """,Boolean.class);
        if(!Boolean.TRUE.equals(safe))throw new IllegalStateException("Unsafe migration identity");
        Flyway.configure().dataSource(ds).initSql("SET ROLE adops_owner").locations("classpath:db/migration")
            .cleanDisabled(true).validateOnMigrate(true).outOfOrder(false).load().migrate();
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));var json=new ObjectMapper();
        var baseline=CatalogBootstrap.baseline(json,catalogPath);
        tx.executeWithoutResult(t->{db.execute("SET LOCAL ROLE adops_owner");
            if(!"adops_owner".equals(db.queryForObject("SELECT current_user",String.class)))throw new IllegalStateException("Migration owner role missing");
            new CatalogStore(db,json).importBaseline(baseline.snapshot(),baseline.sha256());
        });
    }
    private static String required(String key){return Objects.requireNonNull(System.getenv(key),"Required staging migration configuration");}
}
