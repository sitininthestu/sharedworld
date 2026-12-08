use sw_contracts::*;
use sw_core::service::{compatibility, members, session, snapshots, worlds};
use sw_core::time;
use sw_testkit::*;

fn profile() -> CompatibilityProfile {
    serde_json::from_value(serde_json::json!({
        "format":1, "minecraftVersion":"1.21.11", "loader":"fabric", "loaderVersion":"0.18.2",
        "mods":{"example":"1.0"}, "configHashes":{"example.toml":"a".repeat(64)}
    })).unwrap()
}

async fn create(env: &TestEnv) -> CreateWorldResult {
    worlds::create_compatible_world(&env.svc, &owner(), &CompatibleCreateWorldRequest {
        world: CreateWorldRequest { name: Some(serde_json::json!("Strict World")), ..Default::default() },
        compatibility: profile(),
    }, time::now()).await.unwrap()
}

#[tokio::test]
async fn profile_is_pinned_before_authority_and_legacy_entry_cannot_bypass_it() {
    let env = TestEnv::new().await;
    let created = create(&env).await;
    let wid = &created.world.summary.id;
    let json = env.svc.repository.get_world_compatibility_json(wid).await.unwrap().unwrap();
    assert_eq!(serde_json::from_str::<CompatibilityProfile>(&json).unwrap(), profile());
    let denied = session::enter_session(&env.svc, &owner(), wid, &EnterSessionRequest::default(), time::now()).await.unwrap_err();
    assert_eq!(denied.code, "compatibility_profile_required");
    let mut changed = profile();
    changed.mods.insert("example".into(), "2.0".into());
    let denied = session::enter_compatible_session(&env.svc, &owner(), wid, &CompatibleEnterSessionRequest {
        session: EnterSessionRequest::default(), compatibility: changed,
    }, time::now()).await.unwrap_err();
    assert_eq!(denied.code, "modpack_mismatch");
    let runtime = session::runtime_status(&env.svc, &owner(), wid, time::now()).await.unwrap();
    assert_eq!(runtime.runtime_epoch, created.initial_upload_assignment.runtime_epoch);
    let accepted = session::enter_compatible_session(&env.svc, &owner(), wid, &CompatibleEnterSessionRequest {
        session: EnterSessionRequest::default(), compatibility: profile(),
    }, time::now()).await.unwrap();
    assert!(accepted.assignment.is_some());
}

#[tokio::test]
async fn rejected_candidates_never_register_and_waiter_promotion_rechecks_the_profile() {
    let env = TestEnv::new().await;
    let created = create(&env).await;
    let wid = &created.world.summary.id;
    let now = time::now();
    let unauthorized = session::enter_compatible_session(&env.svc, &guest(), wid, &CompatibleEnterSessionRequest {
        session: EnterSessionRequest::default(), compatibility: profile(),
    }, now).await.unwrap_err();
    assert_eq!(unauthorized.code, "forbidden");
    let invite = members::create_invite(&env.svc, &owner(), wid, now).await.unwrap();
    members::redeem_invite(&env.svc, &guest(), &RedeemInviteRequest { code: Some(serde_json::json!(invite.code)) }, now).await.unwrap();
    let waiting = session::enter_compatible_session(&env.svc, &guest(), wid, &CompatibleEnterSessionRequest {
        session: EnterSessionRequest::default(), compatibility: profile(),
    }, now).await.unwrap();
    assert_eq!(waiting.action, EnterSessionAction::Wait);
    let request = ObserveWaitingRequest { waiter_session_id: waiting.waiter_session_id.map(serde_json::Value::String) };
    let legacy = session::observe_waiting(&env.svc, &guest(), wid, &request, now).await.unwrap_err();
    assert_eq!(legacy.code, "compatibility_profile_required");
    let mut changed = profile();
    changed.config_hashes.clear();
    let denied = session::observe_compatible_waiting(&env.svc, &guest(), wid, &CompatibleObserveWaitingRequest {
        waiting: request.clone(), compatibility: changed,
    }, now).await.unwrap_err();
    assert_eq!(denied.code, "modpack_mismatch");
    let accepted = session::observe_compatible_waiting(&env.svc, &guest(), wid, &CompatibleObserveWaitingRequest {
        waiting: request, compatibility: profile(),
    }, now).await.unwrap();
    assert_eq!(accepted.action, ObserveWaitingAction::Wait);
}

#[tokio::test]
async fn snapshot_finalization_cannot_replace_or_bypass_the_baseline() {
    let env = TestEnv::new().await;
    let created = create(&env).await;
    let wid = &created.world.summary.id;
    let assignment = created.initial_upload_assignment;
    let snapshot = FinalizeSnapshotRequest { runtime_epoch: Some(assignment.runtime_epoch),
        host_token: Some(assignment.host_token), ..Default::default() };
    let denied = snapshots::finalize_snapshot(&env.svc, &owner(), wid, &snapshot, time::now()).await.unwrap_err();
    assert_eq!(denied.code, "compatibility_profile_required");
    let mut changed = profile();
    changed.loader = "forge".into();
    let denied = snapshots::finalize_compatible_snapshot(&env.svc, &owner(), wid, &CompatibleFinalizeSnapshotRequest {
        snapshot: snapshot.clone(), compatibility: changed,
    }, time::now()).await.unwrap_err();
    assert_eq!(denied.code, "modpack_mismatch");
    assert!(env.svc.repository.get_latest_snapshot_stamp(wid).await.unwrap().is_none());
    let accepted = snapshots::finalize_compatible_snapshot(&env.svc, &owner(), wid, &CompatibleFinalizeSnapshotRequest {
        snapshot: FinalizeSnapshotRequest { minecraft_version: Some(profile().minecraft_version), ..snapshot },
        compatibility: profile(),
    }, time::now()).await.unwrap();
    assert_eq!(env.svc.repository.get_latest_snapshot_stamp(wid).await.unwrap(), Some(accepted.snapshot_id));
    let json = env.svc.repository.get_world_compatibility_json(wid).await.unwrap().unwrap();
    assert_eq!(serde_json::from_str::<CompatibilityProfile>(&json).unwrap(), profile());
}

#[tokio::test]
async fn legacy_worlds_are_never_silently_adopted_and_invalid_profiles_create_nothing() {
    let env = TestEnv::new().await;
    let legacy = worlds::create_world(&env.svc, &owner(), &CreateWorldRequest {
        name: Some(serde_json::json!("Legacy World")), ..Default::default()
    }, time::now()).await.unwrap();
    let denied = compatibility::require_match(&env.svc, &legacy.world.summary.id, Some(&profile())).await.unwrap_err();
    assert_eq!(denied.code, "compatibility_unconfigured");
    let mut bad = profile();
    bad.format = 0;
    let denied = worlds::create_compatible_world(&env.svc, &owner(), &CompatibleCreateWorldRequest {
        world: CreateWorldRequest { name: Some(serde_json::json!("Invalid World")), ..Default::default() },
        compatibility: bad,
    }, time::now()).await.unwrap_err();
    assert_eq!(denied.code, "invalid_compatibility_profile");
    assert_eq!(worlds::list_worlds(&env.svc, &owner()).await.unwrap().len(), 1);
}
