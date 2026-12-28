package ru.adops.app;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;

/** Mandatory runtime role assertion before startup runners authorize polling or catalog reads. */
@Component
@Profile("staging")
final class StagingDatabaseRoleGuard {
    private final JdbcTemplate db;private final boolean readFixture;
    StagingDatabaseRoleGuard(JdbcTemplate db){this.db=db;this.readFixture=false;}
    @org.springframework.beans.factory.annotation.Autowired StagingDatabaseRoleGuard(JdbcTemplate db,AdopsRuntimeMode mode){this.db=db;this.readFixture=mode.gscReadFixture();}
    void verify(){
        require("""
            SELECT session_user='adops_runtime' AND current_user='adops_runtime' AND current_database()='adops_staging'
               AND r.rolcanlogin AND NOT r.rolinherit AND NOT r.rolsuper AND NOT r.rolbypassrls AND NOT r.rolcreatedb AND NOT r.rolcreaterole AND NOT r.rolreplication
               AND NOT EXISTS(SELECT 1 FROM pg_auth_members m WHERE m.member=r.oid)
            FROM pg_roles r WHERE r.rolname=current_user
            """);
        require("""
            SELECT NOT has_database_privilege(current_user,current_database(),'CREATE,TEMP')
              AND NOT has_schema_privilege(current_user,'public','CREATE')
              AND (SELECT pg_get_userbyid(datdba)='adops_owner' FROM pg_database WHERE datname=current_database())
              AND (SELECT pg_get_userbyid(nspowner)='adops_owner' FROM pg_namespace WHERE nspname='public')
            """);
        require("""
            SELECT count(*)>0 AND bool_and(pg_get_userbyid(c.relowner)='adops_owner' AND c.relrowsecurity AND c.relforcerowsecurity)
              FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
             WHERE n.nspname='public' AND c.relkind IN ('r','p') AND EXISTS(
                 SELECT 1 FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attname='workspace_id' AND a.attnum>0 AND NOT a.attisdropped)
            """);
        require("""
            SELECT NOT EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
               WHERE n.nspname='public' AND c.relkind IN ('r','p','S','v','m','f') AND pg_get_userbyid(c.relowner)<>'adops_owner')
               AND NOT EXISTS(SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND (pg_get_userbyid(p.proowner)<>'adops_owner' OR p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')))
            """);
        require("""
            SELECT has_table_privilege(current_user,'catalog_version','SELECT') AND has_table_privilege(current_user,'catalog_rule','SELECT')
               AND has_table_privilege(current_user,'s1_member','SELECT') AND has_table_privilege(current_user,'flyway_schema_history','SELECT')
               AND NOT has_table_privilege(current_user,'catalog_version','INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
               AND NOT has_table_privilege(current_user,'catalog_rule','INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
               AND NOT has_table_privilege(current_user,'s1_member','INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
               AND NOT has_table_privilege(current_user,'s1_workspace','INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
               AND NOT has_table_privilege(current_user,'flyway_schema_history','INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
            """);
        require("""
            SELECT NOT EXISTS(SELECT 1 FROM information_schema.column_privileges
              WHERE grantee=current_user AND table_schema='public' AND table_name IN ('catalog_version','catalog_rule','s1_member','flyway_schema_history')
                AND privilege_type IN ('INSERT','UPDATE','REFERENCES'))
             AND NOT EXISTS(SELECT 1 FROM information_schema.column_privileges
              WHERE grantee=current_user AND table_schema='public' AND table_name='s1_workspace'
                AND privilege_type IN ('INSERT','UPDATE','REFERENCES') AND NOT(column_name='workspace_id' AND privilege_type='UPDATE'))
             AND NOT EXISTS(SELECT 1 FROM information_schema.role_table_grants WHERE grantee=current_user AND is_grantable='YES')
             AND EXISTS(SELECT 1 FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid JOIN pg_namespace n ON n.oid=c.relnamespace
               JOIN pg_proc p ON p.oid=t.tgfoid WHERE n.nspname='public' AND c.relname='s1_workspace' AND t.tgname='s5_staging_workspace_lock_only'
               AND t.tgenabled IN ('O','A') AND NOT t.tgisinternal AND p.proname='s5_staging_workspace_lock_only' AND NOT p.prosecdef)
            """);
        require("""
            SELECT bool_and(has_table_privilege(current_user,t,'SELECT') AND has_table_privilege(current_user,t,'INSERT')
                  AND NOT has_table_privilege(current_user,t,'UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'))
              FROM unnest(ARRAY['s3_openseo_import','s3_openseo_event','s3_openseo_intent','s3_openseo_response','s3_openseo_result','s3_elmo_import','s3_elmo_event','s3_elmo_intent','s3_elmo_response','s3_elmo_result','s6_stored_plan','s6_stored_run','s6_stored_rule_result','s6_stored_evidence','s3_gsc_page_preview','s3_gsc_page_import','s3_gsc_query_preview','s3_gsc_query_import','s3_ga4_landing_preview','s3_ga4_landing_import','s2_live_v3_static_evidence','s2_live_v3_rule_evidence','s2_live_v4_content_evidence','s2_live_v4_rule_evidence','s2_live_v5_structure_evidence','s2_live_v5_rule_evidence','s3_canonry_graph_import','s3_canonry_graph_event','s3_canonry_graph_intent','s3_canonry_graph_response','s3_canonry_graph_result']) t
            """);
        require("""
            SELECT has_column_privilege(current_user,'s3_openseo_import','status','UPDATE')
              AND has_column_privilege(current_user,'s3_openseo_import','reason','UPDATE')
              AND has_column_privilege(current_user,'s3_elmo_import','status','UPDATE')
              AND has_column_privilege(current_user,'s3_elmo_import','reason','UPDATE')
              AND has_column_privilege(current_user,'s3_canonry_graph_import','status','UPDATE')
              AND has_column_privilege(current_user,'s3_canonry_graph_import','reason','UPDATE')
              AND NOT EXISTS(SELECT 1 FROM information_schema.column_privileges WHERE grantee=current_user AND table_schema='public'
                AND table_name IN ('s3_openseo_import','s3_openseo_event','s3_openseo_intent','s3_openseo_response','s3_openseo_result','s3_elmo_import','s3_elmo_event','s3_elmo_intent','s3_elmo_response','s3_elmo_result','s6_stored_plan','s6_stored_run','s6_stored_rule_result','s6_stored_evidence','s3_gsc_page_preview','s3_gsc_page_import','s3_gsc_query_preview','s3_gsc_query_import','s3_ga4_landing_preview','s3_ga4_landing_import','s2_live_v3_static_evidence','s2_live_v3_rule_evidence','s2_live_v4_content_evidence','s2_live_v4_rule_evidence','s2_live_v5_structure_evidence','s2_live_v5_rule_evidence','s3_canonry_graph_import','s3_canonry_graph_event','s3_canonry_graph_intent','s3_canonry_graph_response','s3_canonry_graph_result')
                AND privilege_type IN ('UPDATE','REFERENCES') AND NOT(table_name IN ('s3_openseo_import','s3_elmo_import','s3_canonry_graph_import') AND privilege_type='UPDATE' AND column_name IN ('status','reason')))
            """);
        require("""
            SELECT bool_and(has_table_privilege(current_user,t,'SELECT') AND has_table_privilege(current_user,t,'INSERT')
                  AND NOT has_table_privilege(current_user,t,'UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'))
              FROM unnest(ARRAY['s3_gsc_grant_attempt','s3_gsc_grant','s3_gsc_grant_event']) t
            """);
        require("""
            SELECT has_table_privilege(current_user,'s3_gsc_grant_nonce','INSERT')
              AND NOT has_table_privilege(current_user,'s3_gsc_grant_nonce','SELECT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
              AND has_table_privilege(current_user,'s3_gsc_grant_secret','INSERT') AND has_table_privilege(current_user,'s3_gsc_grant_secret','DELETE')
              AND NOT has_table_privilege(current_user,'s3_gsc_grant_secret','SELECT,UPDATE,TRUNCATE,REFERENCES,TRIGGER')
              AND NOT has_column_privilege(current_user,'s3_gsc_grant_secret','ciphertext','SELECT')
              AND has_column_privilege(current_user,'s3_gsc_grant_secret','workspace_id','SELECT') AND has_column_privilege(current_user,'s3_gsc_grant_secret','project_id','SELECT') AND has_column_privilege(current_user,'s3_gsc_grant_secret','key_id','SELECT')
              AND has_column_privilege(current_user,'s3_gsc_grant_secret','nonce','SELECT')
              AND has_column_privilege(current_user,'s3_gsc_grant_secret','grant_id','SELECT')
              AND has_column_privilege(current_user,'s3_gsc_grant_attempt','status','UPDATE')
              AND has_column_privilege(current_user,'s3_gsc_grant_attempt','reason','UPDATE')
              AND has_column_privilege(current_user,'s3_gsc_grant','status','UPDATE')
              AND NOT EXISTS(SELECT 1 FROM information_schema.column_privileges WHERE grantee=current_user AND table_schema='public'
                 AND table_name IN ('s3_gsc_grant_attempt','s3_gsc_grant','s3_gsc_grant_event','s3_gsc_grant_secret','s3_gsc_grant_nonce')
                 AND (privilege_type IN ('UPDATE','REFERENCES') AND NOT(privilege_type='UPDATE' AND (table_name='s3_gsc_grant_attempt' AND column_name IN ('status','reason') OR table_name='s3_gsc_grant' AND column_name='status'))
                 OR privilege_type='SELECT' AND (table_name='s3_gsc_grant_nonce' OR table_name='s3_gsc_grant_secret' AND column_name NOT IN ('workspace_id','project_id','grant_id','key_id','nonce','secret_version','refresh_valid_until'))))
            """);
        require("""
            SELECT EXISTS(SELECT 1 FROM pg_roles r WHERE rolname='adops_gsc_fixture_worker' AND NOT rolsuper AND NOT rolbypassrls AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolinherit AND NOT rolreplication
                  AND NOT EXISTS(SELECT 1 FROM pg_auth_members m WHERE m.member=r.oid))
             AND NOT pg_has_role(current_user,'adops_gsc_fixture_worker','MEMBER')
             AND NOT has_table_privilege(current_user,'s3_gsc_fixture_worker_binding','SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
             AND NOT has_any_column_privilege(current_user,'s3_gsc_fixture_worker_binding','SELECT,INSERT,UPDATE,REFERENCES')
             AND NOT has_table_privilege(current_user,'s3_gsc_fixture_inspection_quota_slot','SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
             AND NOT has_any_column_privilege(current_user,'s3_gsc_fixture_inspection_quota_slot','SELECT,INSERT,UPDATE,REFERENCES')
             AND has_column_privilege(current_user,'s3_gsc_grant_secret','refresh_valid_until','SELECT')
             AND has_column_privilege(current_user,'s3_gsc_grant_secret','secret_version','SELECT')
             AND NOT has_any_column_privilege(current_user,'s3_gsc_grant_secret','UPDATE')
            """);
        if(!readFixture)require("SELECT NOT rolcanlogin FROM pg_roles WHERE rolname='adops_gsc_fixture_worker'");
        require("""
            SELECT bool_and(has_table_privilege(current_user,t,'SELECT') AND NOT has_table_privilege(current_user,t,'UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'))
             FROM unnest(ARRAY['s3_gsc_read_plan','s3_gsc_read_job','s3_gsc_read_event','s3_gsc_read_intent','s3_gsc_read_dispatch','s3_gsc_read_completion','s3_gsc_read_result']) t
            """);
        require("""
            SELECT bool_and(NOT has_table_privilege(current_user,t,'INSERT') AND NOT has_any_column_privilege(current_user,t,'INSERT,UPDATE,REFERENCES'))
             FROM unnest(ARRAY['s3_gsc_read_intent','s3_gsc_read_dispatch','s3_gsc_read_completion','s3_gsc_read_result']) t
            """);
        require("""
            SELECT has_table_privilege(current_user,'s3_gsc_read_plan','INSERT') AND has_table_privilege(current_user,'s3_gsc_read_job','INSERT')
            AND has_table_privilege(current_user,'s3_gsc_read_event','INSERT')
            AND has_column_privilege(current_user,'s3_gsc_read_job','status','UPDATE') AND has_column_privilege(current_user,'s3_gsc_read_job','reason','UPDATE')
            AND NOT EXISTS(SELECT 1 FROM information_schema.column_privileges WHERE grantee=current_user AND table_schema='public'
              AND table_name IN ('s3_gsc_read_plan','s3_gsc_read_job','s3_gsc_read_event')
              AND privilege_type IN ('UPDATE','REFERENCES') AND NOT(table_name='s3_gsc_read_job' AND privilege_type='UPDATE' AND column_name IN ('status','reason')))
            """);
        require("""
            SELECT bool_and(has_table_privilege(current_user,t,'SELECT') AND has_table_privilege(current_user,t,'INSERT')
              AND NOT has_table_privilege(current_user,t,'UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
              AND NOT has_any_column_privilege(current_user,t,'UPDATE,REFERENCES')
              AND NOT has_table_privilege('adops_gsc_fixture_worker',t,'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
              AND NOT has_any_column_privilege('adops_gsc_fixture_worker',t,'SELECT,INSERT,UPDATE,REFERENCES'))
            FROM unnest(ARRAY['s6_geo_sample_plan','s6_geo_sample_selection','s6_geo_sample','s6_geo_sample_cell','s6_geo_sample_ref','s2_live_v6_ai_robots_evidence','s2_live_v6_rule_evidence','s6_stored_rule_result','s6_stored_evidence','s6_stored_run','s3_gsc_joint_preview','s3_gsc_joint_import','s6_stored_plan','s3_lighthouse_report_preview','s3_lighthouse_report_import','s3_ga4_ai_referral_preview','s3_ga4_ai_referral_import','s3n_browser_comparison_preview','s3n_browser_comparison_import','s3o_serp_advanced_preview','s3o_serp_advanced_import','s3_lighthouse_delivery_preview','s3_lighthouse_delivery_import','s3_har_image_response_preview','s3_har_image_response_import','s3_canonry_traffic_events_preview','s3_canonry_traffic_events_import','s3_elmo_agent_readiness_preview','s3_elmo_agent_readiness_import','s3_elmo_article_passages_preview','s3_elmo_article_passages_import','s3_har_video_response_preview','s3_har_video_response_import','s3_elmo_audit_manifest_preview','s3_elmo_audit_manifest_import','s3_canonry_agent_journey_preview','s3_canonry_agent_journey_import']) t
            """);
        require("""
            SELECT NOT EXISTS(SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
              WHERE n.nspname='public' AND (p.proname LIKE 's6_geo_%' OR p.proname LIKE 's2i_%' OR p.proname LIKE 's6h_%' OR p.proname LIKE 's3k_joint_%' OR p.proname LIKE 's6i_%' OR p.proname LIKE 's3l_lighthouse_%' OR p.proname LIKE 's6j_%' OR p.proname LIKE 's3m_ai_referral_%' OR p.proname LIKE 's6k_%' OR p.proname LIKE 's6l_%' OR p.proname LIKE 's3n_browser_comparison_%' OR p.proname LIKE 's6m_%' OR p.proname LIKE 's6n_%' OR p.proname LIKE 's6o_%' OR p.proname LIKE 's3o_serp_advanced_%' OR p.proname LIKE 's6p_%' OR p.proname LIKE 's6q_%' OR p.proname LIKE 's3p_lighthouse_delivery_%' OR p.proname LIKE 's6r_%' OR p.proname LIKE 's3q_har_image_response_%' OR p.proname LIKE 's3r_canonry_traffic_events_%' OR p.proname LIKE 's3s_elmo_agent_readiness_%' OR p.proname LIKE 's3t_elmo_article_passages_%' OR p.proname LIKE 's3u_har_video_response_%' OR p.proname LIKE 's3v_elmo_audit_manifest_%' OR p.proname LIKE 's3w_canonry_agent_journey_%' OR p.proname LIKE 's6t_%' OR p.proname LIKE 's6u_%' OR p.proname LIKE 's6v_%' OR p.proname LIKE 's6w_%' OR p.proname LIKE 's6x_%' OR p.proname LIKE 's6y_%' OR p.proname LIKE 's6z_%' OR p.proname LIKE 's6aa_%' OR p.proname LIKE 's6ab_%' OR p.proname LIKE 's6ac_%' OR p.proname LIKE 's6ae_%' OR p.proname LIKE 's6ad_%' OR p.proname LIKE 's6s_%')
              AND has_function_privilege('adops_gsc_fixture_worker',p.oid,'EXECUTE'))
            """);
        require("""
            SELECT (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3k_joint_country','s3k_joint_normalized_digest','s3k_joint_validate','s3k_joint_preview_guard','s3k_joint_import_guard')
                  AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION'))=5
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s6i_new_rule','s6i_legacy_revision','s6i_declaration_digest','s6i_joint_source_data','s6i_policies','s6i_expected')
                  AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION'))=6
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3l_lighthouse_token','s3l_lighthouse_normalized_digest','s3l_lighthouse_validate','s3l_lighthouse_preview_guard','s3l_lighthouse_import_guard')
                  AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION'))=5
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s6j_new_rule','s6j_legacy_revision','s6j_lighthouse_declaration_digest','s6j_lighthouse_source_data','s6j_expected')
                  AND NOT p.prosecdef
                  AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION'))=5
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3m_ai_referral_time','s3m_ai_referral_declaration_digest','s3m_ai_referral_normalized_digest','s3m_ai_referral_preview_digest','s3m_ai_referral_request_digest','s3m_ai_referral_validate','s3m_ai_referral_preview_proof','s3m_ai_referral_import_proof','s3m_ai_referral_preview_guard','s3m_ai_referral_import_guard')
                  AND NOT p.prosecdef
                  AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION'))=10
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s6k_new_rule','s6k_legacy_revision','s6k_ga4_ai_referral_source_data','s6k_expected')
                  AND NOT p.prosecdef
                  AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION'))=4
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s6l_prior_revision','s6l_policy','s6l_elmo_source_data','s6l_expected')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION'))=4
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3n_browser_comparison_binding_digest','s3n_browser_comparison_declaration_digest','s3n_browser_comparison_normalized_digest','s3n_browser_comparison_preview_digest','s3n_browser_comparison_request_digest','s3n_browser_comparison_origin_sha','s3n_browser_comparison_time','s3n_browser_comparison_text_measurement','s3n_browser_comparison_canonical_measurement','s3n_browser_comparison_validate','s3n_browser_comparison_preview_proof','s3n_browser_comparison_import_proof','s3n_browser_comparison_preview_guard','s3n_browser_comparison_import_guard')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=14
              AND NOT EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                JOIN LATERAL aclexplode(coalesce(c.relacl,acldefault('r',c.relowner))) a ON true
                WHERE n.nspname='public' AND c.relname IN ('s3n_browser_comparison_preview','s3n_browser_comparison_import','s3o_serp_advanced_preview','s3o_serp_advanced_import','s3_lighthouse_delivery_preview','s3_lighthouse_delivery_import','s3_har_image_response_preview','s3_har_image_response_import','s3_canonry_traffic_events_preview','s3_canonry_traffic_events_import','s3_elmo_agent_readiness_preview','s3_elmo_agent_readiness_import','s3_elmo_article_passages_preview','s3_elmo_article_passages_import','s3_har_video_response_preview','s3_har_video_response_import','s3_elmo_audit_manifest_preview','s3_elmo_audit_manifest_import','s3_canonry_agent_journey_preview','s3_canonry_agent_journey_import') AND a.grantee=0)
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s6m_new_rule','s6m_residual_rules','s6m_residual_sources','s6m_prior_revision','s6m_browser_comparison_source_data','s6m_plan_digest','s6m_plan_proof','s6m_expected','s6m_resolve_groups','s6m_rule_proof','s6m_run_proof','s6n_browser_rule','s6n_residual_rules')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=13
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s6o_rule','s6o_residual_rules','s6o_browser_revision','s6o_legacy_rules','s6o_epoch_ns','s6o_label_rule','s6o_canonry_source_data','s6o_expected','s6o_resolve_groups','s6o_rule_proof')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=10
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3o_serp_advanced_token','s3o_serp_advanced_scalar','s3o_serp_advanced_nested_tokens','s3o_serp_advanced_binding_digest','s3o_serp_advanced_declaration_digest','s3o_serp_advanced_normalized_digest','s3o_serp_advanced_preview_digest','s3o_serp_advanced_request_digest','s3o_serp_advanced_origin_sha','s3o_serp_advanced_observed_time','s3o_serp_advanced_enum','s3o_serp_advanced_url','s3o_serp_advanced_array','s3o_serp_advanced_refs','s3o_serp_advanced_validate','s3o_serp_advanced_preview_proof','s3o_serp_advanced_import_proof','s3o_serp_advanced_preview_guard','s3o_serp_advanced_import_guard')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=19
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3p_lighthouse_delivery_token','s3p_lighthouse_delivery_scalar','s3p_lighthouse_delivery_nested_tokens','s3p_lighthouse_delivery_binding_digest','s3p_lighthouse_delivery_declaration_digest','s3p_lighthouse_delivery_normalized_digest','s3p_lighthouse_delivery_preview_digest','s3p_lighthouse_delivery_request_digest','s3p_lighthouse_delivery_origin_sha','s3p_lighthouse_delivery_enum','s3p_lighthouse_delivery_int','s3p_lighthouse_delivery_observed_time','s3p_lighthouse_delivery_canonical','s3p_lighthouse_delivery_validate','s3p_lighthouse_delivery_preview_proof','s3p_lighthouse_delivery_import_proof','s3p_lighthouse_delivery_preview_guard','s3p_lighthouse_delivery_import_guard')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=18
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3q_har_image_response_token','s3q_har_image_response_scalar','s3q_har_image_response_nested_tokens','s3q_har_image_response_binding_digest','s3q_har_image_response_declaration_digest','s3q_har_image_response_normalized_digest','s3q_har_image_response_preview_digest','s3q_har_image_response_request_digest','s3q_har_image_response_origin_sha','s3q_har_image_response_int','s3q_har_image_response_time','s3q_har_image_response_native_time','s3q_har_image_response_canonical','s3q_har_image_response_validate','s3q_har_image_response_preview_proof','s3q_har_image_response_import_proof','s3q_har_image_response_preview_guard','s3q_har_image_response_import_guard')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=18
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3r_canonry_traffic_events_token','s3r_canonry_traffic_events_scalar','s3r_canonry_traffic_events_nested_tokens','s3r_canonry_traffic_events_binding_digest','s3r_canonry_traffic_events_declaration_digest','s3r_canonry_traffic_events_normalized_digest','s3r_canonry_traffic_events_preview_digest','s3r_canonry_traffic_events_request_digest','s3r_canonry_traffic_events_origin_sha','s3r_canonry_traffic_events_int','s3r_canonry_traffic_events_time','s3r_canonry_traffic_events_native_time','s3r_canonry_traffic_events_canonical','s3r_canonry_traffic_events_validate','s3r_canonry_traffic_events_preview_proof','s3r_canonry_traffic_events_import_proof','s3r_canonry_traffic_events_preview_guard','s3r_canonry_traffic_events_import_guard')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=18
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3s_elmo_agent_readiness_token','s3s_elmo_agent_readiness_scalar','s3s_elmo_agent_readiness_nested_tokens','s3s_elmo_agent_readiness_binding_digest','s3s_elmo_agent_readiness_declaration_digest','s3s_elmo_agent_readiness_normalized_digest','s3s_elmo_agent_readiness_preview_digest','s3s_elmo_agent_readiness_request_digest','s3s_elmo_agent_readiness_origin_hashes','s3s_elmo_agent_readiness_int','s3s_elmo_agent_readiness_time','s3s_elmo_agent_readiness_native_time','s3s_elmo_agent_readiness_canonical','s3s_elmo_agent_readiness_validate','s3s_elmo_agent_readiness_preview_proof','s3s_elmo_agent_readiness_import_proof','s3s_elmo_agent_readiness_preview_guard','s3s_elmo_agent_readiness_import_guard')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=18
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3t_elmo_article_passages_token','s3t_elmo_article_passages_scalar','s3t_elmo_article_passages_nested_tokens','s3t_elmo_article_passages_binding_digest','s3t_elmo_article_passages_declaration_digest','s3t_elmo_article_passages_normalized_digest','s3t_elmo_article_passages_preview_digest','s3t_elmo_article_passages_request_digest','s3t_elmo_article_passages_origin_hashes','s3t_elmo_article_passages_int','s3t_elmo_article_passages_time','s3t_elmo_article_passages_native_time','s3t_elmo_article_passages_canonical','s3t_elmo_article_passages_validate','s3t_elmo_article_passages_preview_proof','s3t_elmo_article_passages_import_proof','s3t_elmo_article_passages_preview_guard','s3t_elmo_article_passages_import_guard')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=18
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3u_har_video_response_token','s3u_har_video_response_scalar','s3u_har_video_response_nested_tokens','s3u_har_video_response_binding_digest','s3u_har_video_response_declaration_digest','s3u_har_video_response_normalized_digest','s3u_har_video_response_preview_digest','s3u_har_video_response_request_digest','s3u_har_video_response_origin_sha','s3u_har_video_response_int','s3u_har_video_response_time','s3u_har_video_response_native_time','s3u_har_video_response_canonical','s3u_har_video_response_validate','s3u_har_video_response_preview_proof','s3u_har_video_response_import_proof','s3u_har_video_response_preview_guard','s3u_har_video_response_import_guard')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=18
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3v_elmo_audit_manifest_token','s3v_elmo_audit_manifest_scalar','s3v_elmo_audit_manifest_nested_tokens','s3v_elmo_audit_manifest_binding_digest','s3v_elmo_audit_manifest_declaration_digest','s3v_elmo_audit_manifest_normalized_digest','s3v_elmo_audit_manifest_preview_digest','s3v_elmo_audit_manifest_request_digest','s3v_elmo_audit_manifest_origin_hashes','s3v_elmo_audit_manifest_int','s3v_elmo_audit_manifest_time','s3v_elmo_audit_manifest_native_time','s3v_elmo_audit_manifest_canonical','s3v_elmo_audit_manifest_validate','s3v_elmo_audit_manifest_preview_proof','s3v_elmo_audit_manifest_import_proof','s3v_elmo_audit_manifest_preview_guard','s3v_elmo_audit_manifest_import_guard')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=18
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s3w_canonry_agent_journey_token','s3w_canonry_agent_journey_scalar','s3w_canonry_agent_journey_nested_tokens','s3w_canonry_agent_journey_binding_digest','s3w_canonry_agent_journey_declaration_digest','s3w_canonry_agent_journey_normalized_digest','s3w_canonry_agent_journey_preview_digest','s3w_canonry_agent_journey_request_digest','s3w_canonry_agent_journey_origin_sha','s3w_canonry_agent_journey_int','s3w_canonry_agent_journey_time','s3w_canonry_agent_journey_native_time','s3w_canonry_agent_journey_canonical','s3w_canonry_agent_journey_validate','s3w_canonry_agent_journey_preview_proof','s3w_canonry_agent_journey_import_proof','s3w_canonry_agent_journey_preview_guard','s3w_canonry_agent_journey_import_guard')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=18
              AND (SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('s6p_rule','s6p_residual_rules','s6p_residual_sources','s6p_outer_revision','s6p_browser_revision','s6p_legacy_rules','s6p_legacy_sources','s6p_declared_project_host_sha','s6p_serp_advanced_source_data','s6p_serp_rows','s6p_expected','s6p_resolve_groups','s6p_rule_proof','s6q_expected','s6q_rule_proof','s6r_prior_outer_revision','s6r_residual_sources','s6r_lighthouse_delivery_source_data','s6r_expected','s6r_rule_proof','s6s_prior_outer_revision','s6s_residual_sources','s6s_har_image_response_source_data','s6s_expected','s6s_rule_proof','s6t_prior_outer_revision','s6t_residual_sources','s6t_residual_rules','s6t_canonry_traffic_events_source_data','s6t_expected','s6t_rule_proof','s6u_geo_comparison_epoch_ns','s6u_geo_comparison_selection_valid','s6u_geo_comparison_original','s6u_geo_comparison_side','s6u_geo_comparison_tokens','s6u_geo_comparison_digest','s6u_geo_comparison_proof','s6v_prior_outer_revision','s6v_residual_sources','s6v_residual_rules','s6v_elmo_agent_readiness_source_data','s6v_expected','s6v_rule_proof','s6w_prior_outer_revision','s6w_residual_sources','s6w_residual_rules','s6w_elmo_article_passages_source_data','s6w_expected','s6w_rule_proof','s6x_prior_outer_revision','s6x_residual_sources','s6x_residual_rules','s6x_har_video_response_source_data','s6x_expected','s6x_rule_proof','s6y_prior_outer_revision','s6y_residual_sources','s6y_residual_rules','s6y_elmo_audit_manifest_source_data','s6y_expected','s6y_rule_proof','s6z_prior_outer_revision','s6z_residual_sources','s6z_residual_rules','s6z_canonry_agent_journey_source_data','s6z_expected','s6z_rule_proof','s6aa_prior_outer_revision','s6aa_residual_sources','s6aa_residual_rules','s6aa_expected','s6aa_rule_proof','s6ab_prior_outer_revision','s6ab_residual_sources','s6ab_residual_rules','s6ab_expected','s6ab_rule_proof','s6ab_manifest_refs','s6ac_prior_outer_revision','s6ac_residual_sources','s6ac_residual_rules','s6ac_expected','s6ac_rule_proof','s6ac_manifest_refs','s6ad_prior_outer_revision','s6ad_residual_sources','s6ad_residual_rules','s6ad_expected','s6ad_rule_proof','s6ad_manifest_refs','s6ae_prior_outer_revision','s6ae_residual_sources','s6ae_residual_rules','s6ae_expected','s6ae_rule_proof','s6ae_manifest_refs')
                  AND NOT p.prosecdef AND has_function_privilege(current_user,p.oid,'EXECUTE')
                  AND NOT has_function_privilege(current_user,p.oid,'EXECUTE WITH GRANT OPTION')
                  AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'))=97
              AND NOT has_column_privilege(current_user,'s6_stored_rule_result','serp_witness_groups','UPDATE')
              AND NOT has_column_privilege('adops_gsc_fixture_worker','s6_stored_rule_result','serp_witness_groups','SELECT,INSERT,UPDATE,REFERENCES')
              AND NOT has_column_privilege(current_user,'s6_stored_rule_result','canonry_issue_witness_groups','UPDATE')
              AND NOT has_column_privilege('adops_gsc_fixture_worker','s6_stored_rule_result','canonry_issue_witness_groups','SELECT,INSERT,UPDATE,REFERENCES')
              AND NOT has_column_privilege(current_user,'s6_stored_rule_result','browser_witness_groups','UPDATE')
              AND NOT has_column_privilege('adops_gsc_fixture_worker','s6_stored_rule_result','browser_witness_groups','SELECT,INSERT,UPDATE,REFERENCES')
              AND NOT has_column_privilege(current_user,'s6_stored_plan','elmo_leader_policy','UPDATE')
              AND NOT has_column_privilege('adops_gsc_fixture_worker','s6_stored_plan','elmo_leader_policy','SELECT,INSERT,UPDATE,REFERENCES')
              AND NOT EXISTS(SELECT 1 FROM information_schema.column_privileges
                WHERE grantee=current_user AND table_schema='public' AND table_name IN ('s6_stored_evidence','s6_stored_run','s3_gsc_joint_preview','s3_gsc_joint_import','s3_lighthouse_report_preview','s3_lighthouse_report_import','s3_ga4_ai_referral_preview','s3_ga4_ai_referral_import','s3n_browser_comparison_preview','s3n_browser_comparison_import','s3o_serp_advanced_preview','s3o_serp_advanced_import','s3_lighthouse_delivery_preview','s3_lighthouse_delivery_import','s3_har_image_response_preview','s3_har_image_response_import','s3_canonry_traffic_events_preview','s3_canonry_traffic_events_import','s3_elmo_agent_readiness_preview','s3_elmo_agent_readiness_import','s3_elmo_article_passages_preview','s3_elmo_article_passages_import','s3_har_video_response_preview','s3_har_video_response_import','s3_elmo_audit_manifest_preview','s3_elmo_audit_manifest_import','s3_canonry_agent_journey_preview','s3_canonry_agent_journey_import') AND is_grantable='YES')
            """);
        require("""
            SELECT (SELECT array_agg(CAST(version AS int) ORDER BY CAST(version AS int)) FROM flyway_schema_history WHERE success AND version IS NOT NULL) = ARRAY[1,2,3,4,5,6,7,8,9,10,11,12,13,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,38,39,40,41,42,43,44,45,46,47,48,49,50,51,52,53,54,55,56,57,58,59,60,61,62,63,64,65,66,67,68,69]
               AND NOT EXISTS(SELECT 1 FROM flyway_schema_history WHERE NOT success)
            """);
    }
    private void require(String query){if(!Boolean.TRUE.equals(db.queryForObject(query,Boolean.class)))throw new IllegalStateException("Unsafe staging database role/schema");}
}
