\set ON_ERROR_STOP on
-- Apply only after one-shot Flyway V069 and catalog import, as adops_migrator.
-- This file is intentionally version-pinned; review grants with every new migration.
SET ROLE adops_owner;
BEGIN;
DO $$
DECLARE expected_tables text[] := ARRAY['catalog_rule', 'catalog_version', 's1_config', 's1_evidence', 's1_fixture_result', 's1_fixture_result_evidence', 's1_job', 's1_job_attempt', 's1_member', 's1_plan', 's1_project', 's1_run', 's1_workspace', 's2_controlled_txt_proof', 's2_domain_claim', 's2_domain_proof', 's2_domain_revocation', 's2_fixture_blob', 's2_fixture_blob_ref', 's2_future_audit_draft', 's2_future_audit_revocation', 's2_live_artifact', 's2_live_consent', 's2_live_consent_revocation', 's2_live_evidence', 's2_live_intent', 's2_live_intent_completion', 's2_live_job', 's2_live_job_attempt', 's2_live_preview', 's2_live_result', 's2_live_run', 's2_live_v2_completion', 's2_live_v2_intent', 's2_live_v2_rule_evidence', 's2_live_v2_walk', 's2_live_v2_walk_evidence', 's2_scope_version', 's2_sim_completion', 's2_sim_intent', 's2_sim_session', 's2_txt_verification_attempt', 's2_txt_verification_result', 's3_canonry_event', 's3_canonry_import', 's3_canonry_intent', 's3_canonry_response', 's3_canonry_result', 's3_crawlseo_event', 's3_crawlseo_import', 's3_crawlseo_intent', 's3_crawlseo_result', 'flyway_schema_history', 's3_openseo_event', 's3_openseo_import', 's3_openseo_intent', 's3_openseo_response', 's3_openseo_result', 's3_elmo_event', 's3_elmo_import', 's3_elmo_intent', 's3_elmo_response', 's3_elmo_result', 's6_stored_plan', 's6_stored_run', 's6_stored_rule_result', 's6_stored_evidence', 's3_gsc_page_preview', 's3_gsc_page_import', 's3_gsc_query_preview', 's3_gsc_query_import', 's3_ga4_landing_preview', 's3_ga4_landing_import', 's2_live_v3_static_evidence', 's2_live_v3_rule_evidence', 's2_live_v4_content_evidence', 's2_live_v4_rule_evidence', 's2_live_v5_structure_evidence', 's2_live_v5_rule_evidence', 's3_canonry_graph_import', 's3_canonry_graph_event', 's3_canonry_graph_intent', 's3_canonry_graph_response', 's3_canonry_graph_result','s3_gsc_grant_attempt','s3_gsc_grant','s3_gsc_grant_event','s3_gsc_grant_secret','s3_gsc_grant_nonce','s3_gsc_fixture_worker_binding','s3_gsc_read_plan','s3_gsc_read_job','s3_gsc_read_event','s3_gsc_read_intent','s3_gsc_read_dispatch','s3_gsc_read_completion','s3_gsc_read_result','s3_gsc_fixture_inspection_quota_slot','s6_geo_sample_plan','s6_geo_sample_selection','s6_geo_sample','s6_geo_sample_cell','s6_geo_sample_ref','s2_live_v6_ai_robots_evidence','s2_live_v6_rule_evidence','s3_gsc_joint_preview','s3_gsc_joint_import','s3_lighthouse_report_preview','s3_lighthouse_report_import','s3_ga4_ai_referral_preview','s3_ga4_ai_referral_import','s3n_browser_comparison_preview','s3n_browser_comparison_import','s3o_serp_advanced_preview','s3o_serp_advanced_import','s3_lighthouse_delivery_preview','s3_lighthouse_delivery_import','s3_har_image_response_preview','s3_har_image_response_import','s3_canonry_traffic_events_preview','s3_canonry_traffic_events_import','s3_elmo_agent_readiness_preview','s3_elmo_agent_readiness_import','s3_elmo_article_passages_preview','s3_elmo_article_passages_import','s3_har_video_response_preview','s3_har_video_response_import','s3_elmo_audit_manifest_preview','s3_elmo_audit_manifest_import','s3_canonry_agent_journey_preview','s3_canonry_agent_journey_import'];
DECLARE expected_functions text[] := ARRAY['reject_catalog_mutation', 's1_evidence_insert_guard', 's1_fixture_code_list_valid', 's1_fixture_result_commit_guard', 's1_fixture_result_evidence_insert_guard', 's1_fixture_result_insert_guard', 's1_job_guard', 's1_reject_evidence_mutation', 's1_reject_immutable', 's1_reject_terminal', 's1_run_guard', 's2_check_sim_session', 's2_claim_insert_guard', 's2_fixture_blob_commit_guard', 's2_fixture_blob_guard', 's2_fixture_ref_guard', 's2_immutable', 's2_lock_fixture_claim', 's2_lock_project', 's2_proof_insert_guard', 's2_public_name_shape', 's2_require_current_fixture_scope', 's2_revocation_insert_guard', 's2_scope_digest', 's2_scope_insert_guard', 's2_sim_completion_guard', 's2_sim_intent_guard', 's2_sim_open_guard', 's2c_active_claim', 's2c_attempt_guard', 's2c_controlled_disabled', 's2c_draft_digest', 's2c_draft_guard', 's2c_draft_revoke_guard', 's2c_result_guard', 's2d_artifact_reference', 's2d_claim', 's2d_completion_guard', 's2d_consent_digest', 's2d_consent_guard', 's2d_consent_is_current', 's2d_consent_revoke_guard', 's2d_controlled_gate', 's2d_current_consent', 's2d_current_draft', 's2d_current_proofs', 's2d_evidence_guard', 's2d_intent_guard', 's2d_job_event', 's2d_job_guard', 's2d_live_artifact_bytes', 's2d_live_artifact_guard', 's2d_live_gate', 's2d_match_has_proof', 's2d_pilot_policy', 's2d_preview_current', 's2d_preview_digest', 's2d_preview_guard', 's2d_proof_expiry', 's2d_result_guard', 's2d_result_terminal_commit', 's2d_run_guard', 's2d_seed_jobs', 's2e_body_used', 's2e_claim', 's2e_completion_guard', 's2e_intent_guard', 's2e_link_guard', 's2e_result_evidence_commit', 's2e_validate_preview', 's2e_walk_evidence_guard', 's2e_walk_guard', 's3_canonry_binding_gate', 's3_canonry_claim', 's3_canonry_current', 's3_canonry_import_guard', 's3_canonry_request_digest', 's3_canonry_status_event', 's3_crawlseo_binding_gate', 's3_crawlseo_claim', 's3_crawlseo_current', 's3_crawlseo_import_guard', 's3_crawlseo_intent_event', 's3_crawlseo_intent_guard', 's3_crawlseo_normalized', 's3_crawlseo_request_digest', 's3_crawlseo_result_commit', 's3_crawlseo_result_guard', 's3_crawlseo_status_event', 's3b_body_used', 's3b_bool', 's3b_count', 's3b_coverage', 's3b_intent_event', 's3b_intent_guard', 's3b_response_guard', 's3b_result_commit', 's3b_result_guard', 's3b_score', 's3b_sha', 's3b_shape', 's3b_time', 's3b_token', 's3_openseo_binding_gate', 's3_openseo_current', 's3_openseo_request_digest', 's3_openseo_import_guard', 's3_openseo_status_event', 's3_openseo_claim', 's3c_body_used', 's3c_intent_guard', 's3c_intent_event', 's3c_response_guard', 's3c_shape', 's3c_count', 's3c_bool', 's3c_token', 's3c_sha', 's3c_time', 's3c_score', 's3c_coverage', 's3c_result_guard', 's3c_result_commit', 's3_elmo_binding_gate', 's3_elmo_current', 's3_elmo_request_digest', 's3_elmo_import_guard', 's3_elmo_status_event', 's3_elmo_claim', 's3d_body_used', 's3d_intent_guard', 's3d_intent_event', 's3d_response_guard', 's3d_shape', 's3d_count', 's3d_bool', 's3d_token', 's3d_sha', 's3d_time', 's3d_assessment', 's3d_hash_array', 's3d_result_guard', 's3d_result_commit', 's6_supported_rule', 's6_source_data', 's6_plan_guard', 's6_run_guard', 's6_child_plan', 's6_evidence_guard', 's6_result_guard', 's6_run_commit', 's3f_shape', 's3f_sha', 's3f_digest_field', 's3f_normalized_digest', 's3f_preview_guard', 's3f_import_guard', 's3g_normalized_digest', 's3g_preview_guard', 's3g_import_guard', 's3h_normalized_digest', 's3h_preview_guard', 's3h_import_guard', 's2f_static_rule', 's2f_enum', 's2f_int', 's2f_enum_array', 's2f_validate_static_policy', 's2f_target_policies', 's2f_validate_facts', 's2f_static_guard', 's2f_link_guard', 's2f_result_evidence_commit', 's2g_content_rule', 's2g_sorted_text_array', 's2g_hash_array', 's2g_validate_content_policy', 's2g_target_policies', 's2g_validate_facts', 's2g_static_guard', 's2g_link_guard', 's2g_result_evidence_commit', 's6d_new_rule', 's6d_expected', 's2h_structure_rule', 's2h_missing_sources', 's2h_validate_structure_policy', 's2h_target_policies', 's2h_validate_facts', 's2h_static_guard', 's2h_link_guard', 's2h_result_evidence_commit', 's3_canonry_graph_binding_gate', 's3_canonry_graph_current', 's3_canonry_graph_request_digest', 's3_canonry_graph_import_guard', 's3_canonry_graph_status_event', 's3_canonry_graph_claim', 's3i_body_used', 's3i_intent_guard', 's3i_intent_event', 's3i_response_guard', 's3i_coverage', 's3i_result_guard', 's3i_result_commit','s6e_new_rule','s6e_policies','s6e_expected','s3j_current_scope','s3j_gate','s3j_attempt_guard','s3j_grant_guard','s3j_secret_guard','s3j_nonce_guard','s3j_nonce_register','s3j_event_guard','s3j_status_event','s3j_grant_commit','s3j_read_is_worker','s3j_read_pair','s3j_read_worker_gate','s3j_read_sha','s3j_read_records','s3j_read_encode','s3j_read_shape','s3j_read_hash','s3j_read_effective_expiry','s3j_read_version','s3j_read_plan_current','s3j_read_request','s3j_read_validate_plan','s3j_read_plan_guard','s3j_read_reason','s3j_read_active','s3j_read_context_job','s3j_read_context_lease','s3j_read_refresh_uncertain','s3j_read_permission_bad','s3j_read_reauth_causal','s3j_read_job_guard','s3j_read_event_guard','s3j_read_job_event','s3j_read_quota_key','s3j_read_quota_context','s3j_read_quota_reservation','s3j_read_quota_guard','s3j_read_intent_guard','s3j_read_intent_quota','s3j_read_dispatch_guard','s3j_read_completion_guard','s3j_read_refresh_access','s3j_read_cleanup_access','s3j_read_rotating','s3j_read_rotation_commit','s3j_read_nullable_hash','s3j_read_nullable_bool','s3j_read_bounded_int','s3j_read_time','s3j_read_decimal','s3j_read_enum','s3j_read_canonical_ref','s3j_read_url_list','s3j_read_inspection','s3j_read_sitemap','s3j_read_list','s3j_read_result_guard','s3j_read_result_commit','s3j_read_worker_lock_only','s6_geo_sha','s6_geo_iso','s6_geo_epoch_ns','s6_geo_key_valid','s6_geo_declarations_valid','s6_geo_current','s6_geo_select','s6_geo_ratio','s6_geo_derive','s6_geo_plan_guard','s6_geo_selection_guard','s6_geo_plan_children','s6_geo_sample_guard','s6_geo_cell_guard','s6_geo_ref_guard','s6_geo_sample_children','s2i_live_gate','s2i_ai_rule','s2i_required_sources','s2i_iso','s2i_cell_order','s2i_pair_order','s2i_sha','s2i_base_roots','s2i_root_policy','s2i_validate_facts','s2i_evidence_guard','s2i_root_outcome','s2i_link_guard','s2i_result_evidence_commit','s2i_validate_preview_v5','s6h_new_rule','s6h_legacy_revision','s6h_policies','s6h_expected','s3k_joint_country','s3k_joint_normalized_digest','s3k_joint_validate','s3k_joint_preview_guard','s3k_joint_import_guard','s6i_new_rule','s6i_legacy_revision','s6i_declaration_digest','s6i_joint_source_data','s6i_policies','s6i_expected','s3l_lighthouse_token','s3l_lighthouse_normalized_digest','s3l_lighthouse_validate','s3l_lighthouse_preview_guard','s3l_lighthouse_import_guard','s6j_new_rule','s6j_legacy_revision','s6j_lighthouse_declaration_digest','s6j_lighthouse_source_data','s6j_expected','s3m_ai_referral_time','s3m_ai_referral_declaration_digest','s3m_ai_referral_normalized_digest','s3m_ai_referral_preview_digest','s3m_ai_referral_request_digest','s3m_ai_referral_validate','s3m_ai_referral_preview_proof','s3m_ai_referral_import_proof','s3m_ai_referral_preview_guard','s3m_ai_referral_import_guard','s6k_new_rule','s6k_legacy_revision','s6k_ga4_ai_referral_source_data','s6k_expected','s6l_prior_revision','s6l_policy','s6l_elmo_source_data','s6l_expected','s3n_browser_comparison_binding_digest','s3n_browser_comparison_declaration_digest','s3n_browser_comparison_normalized_digest','s3n_browser_comparison_preview_digest','s3n_browser_comparison_request_digest','s3n_browser_comparison_origin_sha','s3n_browser_comparison_time','s3n_browser_comparison_text_measurement','s3n_browser_comparison_canonical_measurement','s3n_browser_comparison_validate','s3n_browser_comparison_preview_proof','s3n_browser_comparison_import_proof','s3n_browser_comparison_preview_guard','s3n_browser_comparison_import_guard','s6m_new_rule','s6m_residual_rules','s6m_residual_sources','s6m_prior_revision','s6m_browser_comparison_source_data','s6m_plan_digest','s6m_plan_proof','s6m_expected','s6m_resolve_groups','s6m_rule_proof','s6m_run_proof','s6n_browser_rule','s6n_residual_rules','s6o_rule','s6o_residual_rules','s6o_browser_revision','s6o_legacy_rules','s6o_epoch_ns','s6o_label_rule','s6o_canonry_source_data','s6o_expected','s6o_resolve_groups','s6o_rule_proof','s3o_serp_advanced_token','s3o_serp_advanced_scalar','s3o_serp_advanced_nested_tokens','s3o_serp_advanced_binding_digest','s3o_serp_advanced_declaration_digest','s3o_serp_advanced_normalized_digest','s3o_serp_advanced_preview_digest','s3o_serp_advanced_request_digest','s3o_serp_advanced_origin_sha','s3o_serp_advanced_observed_time','s3o_serp_advanced_enum','s3o_serp_advanced_url','s3o_serp_advanced_array','s3o_serp_advanced_refs','s3o_serp_advanced_validate','s3o_serp_advanced_preview_proof','s3o_serp_advanced_import_proof','s3o_serp_advanced_preview_guard','s3o_serp_advanced_import_guard','s6p_rule','s6p_residual_rules','s6p_residual_sources','s6p_outer_revision','s6p_browser_revision','s6p_legacy_rules','s6p_legacy_sources','s6p_declared_project_host_sha','s6p_serp_advanced_source_data','s6p_serp_rows','s6p_expected','s6p_resolve_groups','s6p_rule_proof','s6q_expected','s6q_rule_proof','s3p_lighthouse_delivery_token','s3p_lighthouse_delivery_scalar','s3p_lighthouse_delivery_nested_tokens','s3p_lighthouse_delivery_binding_digest','s3p_lighthouse_delivery_declaration_digest','s3p_lighthouse_delivery_normalized_digest','s3p_lighthouse_delivery_preview_digest','s3p_lighthouse_delivery_request_digest','s3p_lighthouse_delivery_origin_sha','s3p_lighthouse_delivery_enum','s3p_lighthouse_delivery_int','s3p_lighthouse_delivery_observed_time','s3p_lighthouse_delivery_canonical','s3p_lighthouse_delivery_validate','s3p_lighthouse_delivery_preview_proof','s3p_lighthouse_delivery_import_proof','s3p_lighthouse_delivery_preview_guard','s3p_lighthouse_delivery_import_guard','s6r_prior_outer_revision','s6r_residual_sources','s6r_lighthouse_delivery_source_data','s6r_expected','s6r_rule_proof','s3q_har_image_response_token','s3q_har_image_response_scalar','s3q_har_image_response_nested_tokens','s3q_har_image_response_binding_digest','s3q_har_image_response_declaration_digest','s3q_har_image_response_normalized_digest','s3q_har_image_response_preview_digest','s3q_har_image_response_request_digest','s3q_har_image_response_origin_sha','s3q_har_image_response_int','s3q_har_image_response_time','s3q_har_image_response_native_time','s3q_har_image_response_canonical','s3q_har_image_response_validate','s3q_har_image_response_preview_proof','s3q_har_image_response_import_proof','s3q_har_image_response_preview_guard','s3q_har_image_response_import_guard','s3r_canonry_traffic_events_token','s3r_canonry_traffic_events_scalar','s3r_canonry_traffic_events_nested_tokens','s3r_canonry_traffic_events_binding_digest','s3r_canonry_traffic_events_declaration_digest','s3r_canonry_traffic_events_normalized_digest','s3r_canonry_traffic_events_preview_digest','s3r_canonry_traffic_events_request_digest','s3r_canonry_traffic_events_origin_sha','s3r_canonry_traffic_events_int','s3r_canonry_traffic_events_time','s3r_canonry_traffic_events_native_time','s3r_canonry_traffic_events_canonical','s3r_canonry_traffic_events_validate','s3r_canonry_traffic_events_preview_proof','s3r_canonry_traffic_events_import_proof','s3r_canonry_traffic_events_preview_guard','s3r_canonry_traffic_events_import_guard','s6s_prior_outer_revision','s6s_residual_sources','s6s_har_image_response_source_data','s6s_expected','s6s_rule_proof','s6t_prior_outer_revision','s6t_residual_sources','s6t_residual_rules','s6t_canonry_traffic_events_source_data','s6t_expected','s6t_rule_proof','s6u_geo_comparison_epoch_ns','s6u_geo_comparison_selection_valid','s6u_geo_comparison_original','s6u_geo_comparison_side','s6u_geo_comparison_tokens','s6u_geo_comparison_digest','s6u_geo_comparison_proof','s3s_elmo_agent_readiness_token','s3s_elmo_agent_readiness_scalar','s3s_elmo_agent_readiness_nested_tokens','s3s_elmo_agent_readiness_binding_digest','s3s_elmo_agent_readiness_declaration_digest','s3s_elmo_agent_readiness_normalized_digest','s3s_elmo_agent_readiness_preview_digest','s3s_elmo_agent_readiness_request_digest','s3s_elmo_agent_readiness_origin_hashes','s3s_elmo_agent_readiness_int','s3s_elmo_agent_readiness_time','s3s_elmo_agent_readiness_native_time','s3s_elmo_agent_readiness_canonical','s3s_elmo_agent_readiness_validate','s3s_elmo_agent_readiness_preview_proof','s3s_elmo_agent_readiness_import_proof','s3s_elmo_agent_readiness_preview_guard','s3s_elmo_agent_readiness_import_guard','s6v_prior_outer_revision','s6v_residual_sources','s6v_residual_rules','s6v_elmo_agent_readiness_source_data','s6v_expected','s6v_rule_proof','s3t_elmo_article_passages_token','s3t_elmo_article_passages_scalar','s3t_elmo_article_passages_nested_tokens','s3t_elmo_article_passages_binding_digest','s3t_elmo_article_passages_declaration_digest','s3t_elmo_article_passages_normalized_digest','s3t_elmo_article_passages_preview_digest','s3t_elmo_article_passages_request_digest','s3t_elmo_article_passages_origin_hashes','s3t_elmo_article_passages_int','s3t_elmo_article_passages_time','s3t_elmo_article_passages_native_time','s3t_elmo_article_passages_canonical','s3t_elmo_article_passages_validate','s3t_elmo_article_passages_preview_proof','s3t_elmo_article_passages_import_proof','s3t_elmo_article_passages_preview_guard','s3t_elmo_article_passages_import_guard','s6w_prior_outer_revision','s6w_residual_sources','s6w_residual_rules','s6w_elmo_article_passages_source_data','s6w_expected','s6w_rule_proof','s3u_har_video_response_token','s3u_har_video_response_scalar','s3u_har_video_response_nested_tokens','s3u_har_video_response_binding_digest','s3u_har_video_response_declaration_digest','s3u_har_video_response_normalized_digest','s3u_har_video_response_preview_digest','s3u_har_video_response_request_digest','s3u_har_video_response_origin_sha','s3u_har_video_response_int','s3u_har_video_response_time','s3u_har_video_response_native_time','s3u_har_video_response_canonical','s3u_har_video_response_validate','s3u_har_video_response_preview_proof','s3u_har_video_response_import_proof','s3u_har_video_response_preview_guard','s3u_har_video_response_import_guard','s6x_prior_outer_revision','s6x_residual_sources','s6x_residual_rules','s6x_har_video_response_source_data','s6x_expected','s6x_rule_proof','s3v_elmo_audit_manifest_token','s3v_elmo_audit_manifest_scalar','s3v_elmo_audit_manifest_nested_tokens','s3v_elmo_audit_manifest_binding_digest','s3v_elmo_audit_manifest_declaration_digest','s3v_elmo_audit_manifest_normalized_digest','s3v_elmo_audit_manifest_preview_digest','s3v_elmo_audit_manifest_request_digest','s3v_elmo_audit_manifest_origin_hashes','s3v_elmo_audit_manifest_int','s3v_elmo_audit_manifest_time','s3v_elmo_audit_manifest_native_time','s3v_elmo_audit_manifest_canonical','s3v_elmo_audit_manifest_validate','s3v_elmo_audit_manifest_preview_proof','s3v_elmo_audit_manifest_import_proof','s3v_elmo_audit_manifest_preview_guard','s3v_elmo_audit_manifest_import_guard','s6y_prior_outer_revision','s6y_residual_sources','s6y_residual_rules','s6y_elmo_audit_manifest_source_data','s6y_expected','s6y_rule_proof','s6z_prior_outer_revision','s6z_residual_sources','s6z_residual_rules','s6z_canonry_agent_journey_source_data','s6z_expected','s6z_rule_proof','s6aa_prior_outer_revision','s6aa_residual_sources','s6aa_residual_rules','s6aa_expected','s6aa_rule_proof','s6ab_prior_outer_revision','s6ab_residual_sources','s6ab_residual_rules','s6ab_expected','s6ab_rule_proof','s6ab_manifest_refs','s6ac_prior_outer_revision','s6ac_residual_sources','s6ac_residual_rules','s6ac_expected','s6ac_rule_proof','s6ac_manifest_refs','s6ad_prior_outer_revision','s6ad_residual_sources','s6ad_residual_rules','s6ad_expected','s6ad_rule_proof','s6ad_manifest_refs','s6ae_prior_outer_revision','s6ae_residual_sources','s6ae_residual_rules','s6ae_expected','s6ae_rule_proof','s6ae_manifest_refs','s3w_canonry_agent_journey_token','s3w_canonry_agent_journey_scalar','s3w_canonry_agent_journey_nested_tokens','s3w_canonry_agent_journey_binding_digest','s3w_canonry_agent_journey_declaration_digest','s3w_canonry_agent_journey_normalized_digest','s3w_canonry_agent_journey_preview_digest','s3w_canonry_agent_journey_request_digest','s3w_canonry_agent_journey_origin_sha','s3w_canonry_agent_journey_int','s3w_canonry_agent_journey_time','s3w_canonry_agent_journey_native_time','s3w_canonry_agent_journey_canonical','s3w_canonry_agent_journey_validate','s3w_canonry_agent_journey_preview_proof','s3w_canonry_agent_journey_import_proof','s3w_canonry_agent_journey_preview_guard','s3w_canonry_agent_journey_import_guard'];
BEGIN
 IF current_database()<>'adops_staging' OR current_user<>'adops_owner' THEN RAISE EXCEPTION 'Wrong staging database or role'; END IF;
 IF (SELECT array_agg(CAST(version AS int) ORDER BY CAST(version AS int)) FROM flyway_schema_history WHERE success AND version IS NOT NULL) IS DISTINCT FROM ARRAY[1,2,3,4,5,6,7,8,9,10,11,12,13,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35,36,37,38,39,40,41,42,43,44,45,46,47,48,49,50,51,52,53,54,55,56,57,58,59,60,61,62,63,64,65,66,67,68,69] OR EXISTS(SELECT 1 FROM flyway_schema_history WHERE NOT success) THEN RAISE EXCEPTION 'Expected exact successful Flyway V001-V013 and V015-V069'; END IF;
 IF EXISTS(SELECT 1 FROM unnest(expected_tables) t WHERE NOT EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace JOIN pg_roles r ON r.oid=c.relowner WHERE n.nspname='public' AND c.relname=t AND c.relkind='r' AND r.rolname='adops_owner')) THEN RAISE EXCEPTION 'Missing or foreign-owned expected table'; END IF;
 IF EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relkind IN ('r','p','v','m','f') AND NOT c.relname=ANY(expected_tables)) THEN RAISE EXCEPTION 'Unexpected staging relation; review grants'; END IF;
 IF EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' AND c.relkind IN ('r','p') AND c.relname ~ '^s[1236]_' AND (NOT c.relrowsecurity OR NOT c.relforcerowsecurity)) THEN RAISE EXCEPTION 'Tenant table missing FORCE RLS'; END IF;
 IF EXISTS(SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace JOIN pg_roles r ON r.oid=p.proowner WHERE n.nspname='public' AND (r.rolname<>'adops_owner' OR p.prosecdef OR NOT p.proname=ANY(expected_functions||ARRAY['s5_staging_workspace_lock_only']))) THEN RAISE EXCEPTION 'Unexpected/privileged staging function; review grants'; END IF;
 IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname='adops_runtime' AND (NOT rolcanlogin OR rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolinherit OR rolreplication)) OR EXISTS(SELECT 1 FROM pg_auth_members m JOIN pg_roles r ON r.oid=m.member WHERE r.rolname='adops_runtime') THEN RAISE EXCEPTION 'Unsafe runtime role flags/membership'; END IF;
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname='adops_gsc_fixture_worker' AND NOT rolcanlogin AND NOT rolsuper AND NOT rolbypassrls AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolinherit AND NOT rolreplication)
 OR EXISTS(SELECT 1 FROM pg_auth_members m JOIN pg_roles r ON r.oid=m.member WHERE r.rolname='adops_gsc_fixture_worker') THEN RAISE EXCEPTION 'Unsafe fixture worker role; provision NOLOGIN separately';END IF;
END $$;
-- SELECT FOR UPDATE OF workspace is required by controlled verification workspace rate cap;
-- give exactly one lockable column, but reject all actual runtime workspace mutations.
CREATE OR REPLACE FUNCTION s5_staging_workspace_lock_only() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF current_user='adops_runtime' THEN RAISE EXCEPTION 'Runtime workspace is preprovisioned and immutable'; END IF;RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS s5_staging_workspace_lock_only ON s1_workspace;
CREATE TRIGGER s5_staging_workspace_lock_only BEFORE UPDATE ON s1_workspace FOR EACH ROW EXECUTE FUNCTION s5_staging_workspace_lock_only();
REVOKE ALL ON SCHEMA public FROM PUBLIC,adops_runtime,adops_gsc_fixture_worker;
GRANT USAGE ON SCHEMA public TO adops_runtime,adops_gsc_fixture_worker;
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM PUBLIC,adops_runtime,adops_gsc_fixture_worker;
REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM PUBLIC,adops_runtime,adops_gsc_fixture_worker;
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA public FROM PUBLIC,adops_runtime,adops_gsc_fixture_worker;
GRANT SELECT ON TABLE
 catalog_rule,
 catalog_version,
 s1_config,
 s1_evidence,
 s1_fixture_result,
 s1_fixture_result_evidence,
 s1_job,
 s1_job_attempt,
 s1_member,
 s1_plan,
 s1_project,
 s1_run,
 s1_workspace,
 s2_controlled_txt_proof,
 s2_domain_claim,
 s2_domain_proof,
 s2_domain_revocation,
 s2_fixture_blob,
 s2_fixture_blob_ref,
 s2_future_audit_draft,
 s2_future_audit_revocation,
 s2_live_artifact,
 s2_live_consent,
 s2_live_consent_revocation,
 s2_live_evidence,
 s2_live_intent,
 s2_live_intent_completion,
 s2_live_job,
 s2_live_job_attempt,
 s2_live_preview,
 s2_live_result,
 s2_live_run,
 s2_live_v2_completion,
 s2_live_v2_intent,
 s2_live_v2_rule_evidence,
 s2_live_v2_walk,
 s2_live_v2_walk_evidence,
 s2_scope_version,
 s2_sim_completion,
 s2_sim_intent,
 s2_sim_session,
 s2_txt_verification_attempt,
 s2_txt_verification_result,
 s3_canonry_event,
 s3_canonry_import,
 s3_canonry_intent,
 s3_canonry_response,
 s3_canonry_result,
 s3_crawlseo_event,
 s3_crawlseo_import,
 s3_crawlseo_intent,
 s3_crawlseo_result,
 s3_openseo_event,
 s3_openseo_import,
 s3_openseo_intent,
 s3_openseo_response,
 s3_openseo_result,
 s3_elmo_event,
 s3_elmo_import,
 s3_elmo_intent,
 s3_elmo_response,
 s3_elmo_result,
 s6_stored_plan,
 s6_stored_run,
 s6_stored_rule_result,
 s6_stored_evidence,
 s3_gsc_page_preview,
 s3_gsc_page_import,
 s3_gsc_query_preview,
 s3_gsc_query_import,
 s3_ga4_landing_preview,
 s3_ga4_landing_import,
 s2_live_v3_static_evidence,
 s2_live_v3_rule_evidence,
 s2_live_v4_content_evidence,
 s2_live_v4_rule_evidence,
 s2_live_v5_structure_evidence,
 s2_live_v5_rule_evidence,
 s3_canonry_graph_import,
 s3_canonry_graph_event,
 s3_canonry_graph_intent,
 s3_canonry_graph_response,
 s3_canonry_graph_result,
 s3_gsc_grant_attempt,
 s3_gsc_grant,
 s3_gsc_grant_event,
 flyway_schema_history TO adops_runtime;
GRANT INSERT ON TABLE
 s1_config,
 s1_evidence,
 s1_fixture_result,
 s1_fixture_result_evidence,
 s1_job,
 s1_job_attempt,
 s1_plan,
 s1_project,
 s1_run,
 s2_controlled_txt_proof,
 s2_domain_claim,
 s2_domain_proof,
 s2_domain_revocation,
 s2_fixture_blob,
 s2_fixture_blob_ref,
 s2_future_audit_draft,
 s2_future_audit_revocation,
 s2_live_artifact,
 s2_live_consent,
 s2_live_consent_revocation,
 s2_live_evidence,
 s2_live_intent,
 s2_live_intent_completion,
 s2_live_job,
 s2_live_job_attempt,
 s2_live_preview,
 s2_live_result,
 s2_live_run,
 s2_live_v2_completion,
 s2_live_v2_intent,
 s2_live_v2_rule_evidence,
 s2_live_v2_walk,
 s2_live_v2_walk_evidence,
 s2_scope_version,
 s2_sim_completion,
 s2_sim_intent,
 s2_sim_session,
 s2_txt_verification_attempt,
 s2_txt_verification_result,
 s3_canonry_event,
 s3_canonry_import,
 s3_canonry_intent,
 s3_canonry_response,
 s3_canonry_result,
 s3_crawlseo_event,
 s3_crawlseo_import,
 s3_crawlseo_intent,
 s3_crawlseo_result,
 s3_openseo_event,
 s3_openseo_import,
 s3_openseo_intent,
 s3_openseo_response,
 s3_openseo_result,
 s3_elmo_event,
 s3_elmo_import,
 s3_elmo_intent,
 s3_elmo_response,
 s3_elmo_result,
 s6_stored_plan,
 s6_stored_run,
 s6_stored_rule_result,
 s6_stored_evidence,
 s3_gsc_page_preview,
 s3_gsc_page_import,
 s3_gsc_query_preview,
 s3_gsc_query_import,
 s3_ga4_landing_preview,
 s3_ga4_landing_import,
 s2_live_v3_static_evidence,
 s2_live_v3_rule_evidence,
 s2_live_v4_content_evidence,
 s2_live_v4_rule_evidence,
 s2_live_v5_structure_evidence,
 s2_live_v5_rule_evidence,
 s3_canonry_graph_import,
 s3_canonry_graph_event,
 s3_canonry_graph_intent,
 s3_canonry_graph_response,
 s3_canonry_graph_result,
 s3_gsc_grant_attempt,
 s3_gsc_grant,
 s3_gsc_grant_event,
 s3_gsc_grant_secret,
 s3_gsc_grant_nonce TO adops_runtime;
-- V029 may write encrypted fixture refresh material but cannot read ciphertext or access a real provider.
GRANT SELECT(workspace_id,project_id,grant_id,key_id,nonce,secret_version,refresh_valid_until) ON s3_gsc_grant_secret TO adops_runtime;
GRANT DELETE ON s3_gsc_grant_secret TO adops_runtime;
GRANT UPDATE(status,reason) ON s3_gsc_grant_attempt TO adops_runtime;
GRANT UPDATE(status) ON s3_gsc_grant TO adops_runtime;
GRANT UPDATE(current_config_id) ON s1_project TO adops_runtime;
GRANT UPDATE(status) ON s1_run TO adops_runtime;
GRANT UPDATE(status,attempt,lease_until,verdict,reason) ON s1_job TO adops_runtime;
GRANT UPDATE(workspace_id) ON s1_workspace TO adops_runtime;
-- Existing immutable claim trigger rejects any update; column grant enables row locking only.
GRANT UPDATE(id) ON s2_domain_claim TO adops_runtime;
GRANT UPDATE(status) ON s2_live_run TO adops_runtime;
GRANT UPDATE(status,verdict,reason) ON s2_live_job TO adops_runtime;
GRANT UPDATE(status,reason) ON s3_crawlseo_import TO adops_runtime;
GRANT UPDATE(status,reason) ON s3_canonry_import TO adops_runtime;
GRANT UPDATE(status,reason) ON s3_canonry_graph_import TO adops_runtime;
GRANT UPDATE(status,reason) ON s3_openseo_import TO adops_runtime;
GRANT UPDATE(status,reason) ON s3_elmo_import TO adops_runtime;
-- V030: API can register/cancel and read masked historical data; no global quota or worker binding access.
GRANT SELECT ON s3_gsc_read_plan,s3_gsc_read_job,s3_gsc_read_event,s3_gsc_read_intent,s3_gsc_read_dispatch,s3_gsc_read_completion,s3_gsc_read_result TO adops_runtime;
GRANT INSERT ON s3_gsc_read_plan,s3_gsc_read_job,s3_gsc_read_event TO adops_runtime;
GRANT UPDATE(status,reason) ON s3_gsc_read_job TO adops_runtime;
-- V031: immutable local GEO sample. No provider worker privileges.
GRANT SELECT,INSERT ON s6_geo_sample_plan,s6_geo_sample_selection,s6_geo_sample,s6_geo_sample_cell,s6_geo_sample_ref TO adops_runtime;
-- V032: immutable typed AI robots declaration evidence, no new worker ACL.
GRANT SELECT,INSERT ON s2_live_v6_ai_robots_evidence,s2_live_v6_rule_evidence TO adops_runtime;
-- V034: immutable normalized joint owner export, no GSC fixture-worker access.
GRANT SELECT,INSERT ON s3_gsc_joint_preview,s3_gsc_joint_import TO adops_runtime;
-- V036: immutable masked owner Lighthouse report, no provider worker access.
GRANT SELECT,INSERT ON s3_lighthouse_report_preview,s3_lighthouse_report_import TO adops_runtime;
-- V038: immutable masked owner GA4 session-source observation; no provider worker access.
GRANT SELECT,INSERT ON s3_ga4_ai_referral_preview,s3_ga4_ai_referral_import TO adops_runtime;
-- V041: immutable normalized owner browser observations, no provider worker access.
GRANT SELECT,INSERT ON s3n_browser_comparison_preview,s3n_browser_comparison_import TO adops_runtime;
GRANT SELECT,INSERT ON s3o_serp_advanced_preview,s3o_serp_advanced_import TO adops_runtime;
GRANT SELECT,INSERT ON s3_lighthouse_delivery_preview,s3_lighthouse_delivery_import TO adops_runtime;
GRANT SELECT,INSERT ON s3_har_image_response_preview,s3_har_image_response_import TO adops_runtime;
-- V052 source-only immutable masked Canonry traffic observations; no worker privileges.
GRANT SELECT,INSERT ON s3_canonry_traffic_events_preview,s3_canonry_traffic_events_import TO adops_runtime;
-- V055 source-only immutable masked Elmo Agent Readiness; no worker privileges.
GRANT SELECT,INSERT ON s3_elmo_agent_readiness_preview,s3_elmo_agent_readiness_import TO adops_runtime;
-- V057 source-only Elmo editorial passage diagnostic; no worker privileges.
GRANT SELECT,INSERT ON s3_elmo_article_passages_preview,s3_elmo_article_passages_import TO adops_runtime;
-- V059 source-only masked HAR video response; no worker privileges.
GRANT SELECT,INSERT ON s3_har_video_response_preview,s3_har_video_response_import TO adops_runtime;
GRANT SELECT,INSERT ON s3_elmo_audit_manifest_preview,s3_elmo_audit_manifest_import TO adops_runtime;
GRANT SELECT,INSERT ON s3_canonry_agent_journey_preview,s3_canonry_agent_journey_import TO adops_runtime;
-- Scope-limited fixture worker (NOLOGIN in ordinary staging). No attempt, inbox, catalog mutation, or generic access.
GRANT SELECT ON s1_project,s1_config,s1_member,s2_domain_claim,s2_domain_proof,s2_domain_revocation,s2_scope_version,flyway_schema_history,
 s3_gsc_fixture_worker_binding,s3_gsc_grant,s3_gsc_grant_secret,s3_gsc_grant_event,s3_gsc_read_plan,s3_gsc_read_job,s3_gsc_read_event,s3_gsc_read_intent,s3_gsc_read_dispatch,s3_gsc_read_completion,s3_gsc_read_result,s3_gsc_fixture_inspection_quota_slot TO adops_gsc_fixture_worker;
GRANT UPDATE(current_config_id) ON s1_project TO adops_gsc_fixture_worker;
GRANT UPDATE(id) ON s2_domain_claim TO adops_gsc_fixture_worker;
GRANT UPDATE(status) ON s3_gsc_grant TO adops_gsc_fixture_worker;
GRANT UPDATE(nonce,ciphertext,secret_version,refresh_valid_until) ON s3_gsc_grant_secret TO adops_gsc_fixture_worker;
GRANT DELETE ON s3_gsc_grant_secret TO adops_gsc_fixture_worker;
GRANT UPDATE(status,reason) ON s3_gsc_read_job TO adops_gsc_fixture_worker;
GRANT INSERT ON s3_gsc_grant_nonce,s3_gsc_grant_event,s3_gsc_read_event,s3_gsc_read_intent,s3_gsc_read_dispatch,s3_gsc_read_completion,s3_gsc_read_result,s3_gsc_fixture_inspection_quota_slot TO adops_gsc_fixture_worker;
DO $$ DECLARE f record;BEGIN
 FOR f IN SELECT n.nspname,p.proname,pg_get_function_identity_arguments(p.oid) AS args FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
 WHERE n.nspname='public' AND (p.proname LIKE 's3j_read_%' OR p.proname IN ('s2_lock_project','s2_require_current_fixture_scope','s2_immutable','s3j_current_scope','s3j_grant_guard','s3j_secret_guard','s3j_nonce_guard','s3j_nonce_register','s3j_event_guard','s3j_status_event')) LOOP
  EXECUTE format('GRANT EXECUTE ON FUNCTION %I.%I(%s) TO adops_gsc_fixture_worker',f.nspname,f.proname,f.args);
 END LOOP;
END $$;
-- Every application function is invoker-only and narrowly version-pinned above.
-- Trigger functions are also granted so invoker helper calls and trigger paths work;
-- none can be called as a trigger outside a trigger or bypass RLS/ACL.
DO $$ DECLARE f record;BEGIN
 FOR f IN SELECT n.nspname,p.proname,pg_get_function_identity_arguments(p.oid) AS args FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' LOOP
  EXECUTE format('GRANT EXECUTE ON FUNCTION %I.%I(%s) TO adops_runtime',f.nspname,f.proname,f.args);
 END LOOP;
END $$;
-- No sequence is used by application UUID keys. Do not blanket grant future sequences.
ALTER DEFAULT PRIVILEGES FOR ROLE adops_owner REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;
ALTER DEFAULT PRIVILEGES FOR ROLE adops_owner REVOKE ALL ON TABLES FROM PUBLIC,adops_runtime,adops_gsc_fixture_worker;
ALTER DEFAULT PRIVILEGES FOR ROLE adops_owner REVOKE ALL ON SEQUENCES FROM PUBLIC,adops_runtime,adops_gsc_fixture_worker;
COMMIT;
RESET ROLE;
