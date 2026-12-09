use sw_contracts::*;
use sw_core::service::{members, session, snapshots, solo, worlds};
use sw_core::time;
use sw_testkit::*;

fn profile() -> CompatibilityProfile {
    serde_json::from_value(serde_json::json!({"format":1,"minecraftVersion":"1.21.11","loader":"fabric",
        "loaderVersion":"0.18.2","mods":{},"configHashes":{}})).unwrap()
}

#[tokio::test]
async fn filesystem_deployment_can_use_the_create_wizard_without_an_external_storage_account() {
    let env = TestEnv::new().await;
    let account = env.svc.storage_links.get_storage_account_summary(&owner(), None).await.unwrap();
    assert_eq!(account.provider, StorageProviderType::R2);
    assert!(account.linked && account.healthy);
    let created = worlds::create_solo_world(&env.svc, &owner(), &serde_json::from_value(serde_json::json!({
        "name":"Local Test", "compatibility":profile(), "hostingProtocol":2,
        "useLinkedStorageAccount":true,
        "importSource":{"type":"local-save","id":"fresh-test-world"}
    })).unwrap(), time::now()).await.unwrap();
    assert_eq!(created.world.summary.storage_provider, StorageProviderType::R2);
    let drive = TestEnv::with_fake_drive().await;
    let unavailable = drive.svc.storage_links.get_storage_account_summary(&owner(), Some(StorageProviderType::R2)).await.unwrap();
    assert!(!unavailable.linked && !unavailable.healthy);
}
async fn create(env: &TestEnv) -> CreateWorldResult {
    worlds::create_solo_world(&env.svc, &owner(), &serde_json::from_value(serde_json::json!({
        "name":"Solo World", "compatibility":profile(), "hostingProtocol":2
    })).unwrap(), time::now()).await.unwrap()
}
async fn invite(env: &TestEnv, wid: &str) {
    let code = members::create_invite(&env.svc, &owner(), wid, time::now()).await.unwrap().code;
    members::redeem_invite(&env.svc, &guest(), &RedeemInviteRequest { code: Some(serde_json::json!(code)) }, time::now()).await.unwrap();
}
fn entry() -> SoloEnterSessionRequest {
    serde_json::from_value(serde_json::json!({"hostingProtocol":2,"compatibility":profile()})).unwrap()
}
fn beat(assignment: &HostAssignment, ready: bool, target: Option<&str>) -> SoloHeartbeatRequest {
    serde_json::from_value(serde_json::json!({"hostingProtocol":2,"runtimeEpoch":assignment.runtime_epoch,
        "hostToken":assignment.host_token,"worldReady":ready,"joinTarget":target,"minecraftVersion":"1.21.11"})).unwrap()
}

#[tokio::test]
async fn invited_member_can_enter_first_without_creator_and_get_latest_snapshot() {
    let env = TestEnv::new().await;
    let created = create(&env).await;
    let wid = &created.world.summary.id;
    invite(&env, wid).await;
    let initial = &created.initial_upload_assignment;
    let saved = snapshots::finalize_compatible_snapshot(&env.svc, &owner(), wid,
        &CompatibleFinalizeSnapshotRequest { compatibility: profile(), snapshot: FinalizeSnapshotRequest {
            runtime_epoch: Some(initial.runtime_epoch), host_token: Some(initial.host_token.clone()),
            minecraft_version: Some("1.21.11".into()), ..Default::default()
        } }, time::now()).await.unwrap();
    session::release_host(&env.svc, &owner(), wid, &serde_json::from_value(serde_json::json!({
        "runtimeEpoch":initial.runtime_epoch,"hostToken":initial.host_token,"graceful":true
    })).unwrap(), time::now()).await.unwrap();
    // No creator session or socket is required from this point onward.
    let entered = session::enter_solo_session(&env.svc, &guest(), wid, &entry(), time::now()).await.unwrap();
    let assignment = entered.assignment.unwrap();
    assert_eq!(assignment.player_uuid, guest().player_uuid);
    assert_eq!(entered.world.last_snapshot_id, Some(saved.snapshot_id));
    assert_eq!(entered.world.owner_uuid, owner().player_uuid);
    let live = solo::heartbeat(&env.svc, &guest(), wid, &beat(&assignment, true, None), time::now()).await.unwrap();
    assert_eq!(live.heartbeat.runtime.phase, WorldRuntimePhase::HostLive);
    assert!(live.heartbeat.runtime.join_target.is_none());
    assert!(live.negotiation.joiners.is_empty());
    let creator_later = session::enter_solo_session(&env.svc, &owner(), wid, &entry(), time::now()).await.unwrap();
    assert_eq!(creator_later.action, EnterSessionAction::Wait);
    assert!(creator_later.assignment.is_none());
    assert_eq!(creator_later.runtime.host_uuid.as_deref(), Some(guest().player_uuid.as_str()));
    assert!(solo::heartbeat(&env.svc, &owner(), wid, &beat(initial, true, None), time::now()).await.is_err());
}

#[tokio::test]
async fn solo_is_live_without_target_and_join_requests_never_automatically_publish() {
    let env = TestEnv::new().await;
    let created = create(&env).await;
    let wid = &created.world.summary.id;
    let a = &created.initial_upload_assignment;
    let starting = solo::heartbeat(&env.svc, &owner(), wid, &beat(a, false, None), time::now()).await.unwrap();
    assert_eq!(starting.heartbeat.runtime.phase, WorldRuntimePhase::HostStarting);
    let live = solo::heartbeat(&env.svc, &owner(), wid, &beat(a, true, None), time::now()).await.unwrap();
    assert_eq!(live.heartbeat.runtime.phase, WorldRuntimePhase::HostLive);
    invite(&env, wid).await;
    let pending = session::enter_solo_session(&env.svc, &guest(), wid, &entry(), time::now()).await.unwrap();
    assert_eq!(pending.action, EnterSessionAction::Wait);
    let heartbeat = solo::heartbeat(&env.svc, &owner(), wid, &beat(a, true, None), time::now()).await.unwrap();
    assert!(heartbeat.heartbeat.runtime.join_target.is_none());
    assert_eq!(heartbeat.negotiation.joiners.len(), 1);
    assert_eq!(heartbeat.negotiation.joiners[0].player_uuid, guest().player_uuid);
    let denied = solo::heartbeat(&env.svc, &owner(), wid, &beat(a, true, Some("join.example:25565")), time::now()).await.unwrap_err();
    assert_eq!(denied.code, "publication_consent_required");
    let request = SoloPublicationRequest { runtime_epoch: a.runtime_epoch, host_token: a.host_token.clone(),
        negotiation_id: heartbeat.negotiation.negotiation_id.unwrap(), compatibility: profile() };
    assert!(solo::consent_publication(&env.svc, &guest(), wid, &request, time::now()).await.is_err());
    solo::consent_publication(&env.svc, &owner(), wid, &request, time::now()).await.unwrap();
    let published = solo::heartbeat(&env.svc, &owner(), wid, &beat(a, true, Some("join.example:25565")), time::now()).await.unwrap();
    assert_eq!(published.heartbeat.runtime.join_target.as_deref(), Some("join.example:25565"));
    let connected = session::enter_solo_session(&env.svc, &guest(), wid, &entry(), time::now()).await.unwrap();
    assert_eq!(connected.action, EnterSessionAction::Connect);
}

#[tokio::test]
async fn wrong_protocol_and_stale_request_cannot_publish_or_claim() {
    let env = TestEnv::new().await;
    let created = create(&env).await;
    let wid = &created.world.summary.id;
    let a = &created.initial_upload_assignment;
    let old = session::enter_compatible_session(&env.svc, &owner(), wid, &CompatibleEnterSessionRequest {
        session: EnterSessionRequest::default(), compatibility: profile()
    }, time::now()).await.unwrap_err();
    assert_eq!(old.code, "hosting_protocol_mismatch");
    let old_beat = session::heartbeat_host(&env.svc, &owner(), wid, &HeartbeatRequest {
        runtime_epoch: Some(a.runtime_epoch), host_token: Some(a.host_token.clone()), ..Default::default()
    }, time::now()).await.unwrap_err();
    assert_eq!(old_beat.code, "hosting_protocol_mismatch");
    solo::heartbeat(&env.svc, &owner(), wid, &beat(a, true, None), time::now()).await.unwrap();
    let stale = SoloPublicationRequest { runtime_epoch: a.runtime_epoch, host_token: a.host_token.clone(),
        negotiation_id: "fabricated".into(), compatibility: profile() };
    assert_eq!(solo::consent_publication(&env.svc, &owner(), wid, &stale, time::now()).await.unwrap_err().code, "stale_host_negotiation");
    invite(&env, wid).await;
    let waiting = session::enter_solo_session(&env.svc, &guest(), wid, &entry(), time::now()).await.unwrap();
    let response = solo::heartbeat(&env.svc, &owner(), wid, &beat(a, true, None), time::now()).await.unwrap();
    let old_ticket = response.negotiation.negotiation_id.unwrap();
    session::cancel_waiting(&env.svc, &guest(), wid, &WaiterSessionRequest {
        waiter_session_id: waiting.waiter_session_id.map(serde_json::Value::String)
    }, time::now()).await.unwrap();
    let cancelled = SoloPublicationRequest { negotiation_id: old_ticket, ..stale };
    assert_eq!(solo::consent_publication(&env.svc, &owner(), wid, &cancelled, time::now()).await.unwrap_err().code, "stale_host_negotiation");
}

#[tokio::test]
async fn publication_consent_expires_and_cancellation_invalidates_an_already_granted_permit() {
    let env = TestEnv::new().await;
    let created = create(&env).await;
    let wid = &created.world.summary.id;
    let a = &created.initial_upload_assignment;
    let now = time::now();
    solo::heartbeat(&env.svc, &owner(), wid, &beat(a, true, None), now).await.unwrap();
    invite(&env, wid).await;
    let waiting = session::enter_solo_session(&env.svc, &guest(), wid, &entry(), now).await.unwrap();
    let response = solo::heartbeat(&env.svc, &owner(), wid, &beat(a, true, None), now).await.unwrap();
    let request = SoloPublicationRequest { runtime_epoch: a.runtime_epoch, host_token: a.host_token.clone(),
        negotiation_id: response.negotiation.negotiation_id.unwrap(), compatibility: profile() };
    solo::consent_publication(&env.svc, &owner(), wid, &request, now).await.unwrap();
    let later = now + chrono::Duration::seconds(11);
    let expired = solo::heartbeat(&env.svc, &owner(), wid, &beat(a, true, Some("join.example:25565")), later).await.unwrap_err();
    assert_eq!(expired.code, "publication_consent_required");
    solo::consent_publication(&env.svc, &owner(), wid, &request, later).await.unwrap();
    session::cancel_waiting(&env.svc, &guest(), wid, &WaiterSessionRequest {
        waiter_session_id: waiting.waiter_session_id.map(serde_json::Value::String)
    }, later).await.unwrap();
    let cancelled = solo::heartbeat(&env.svc, &owner(), wid, &beat(a, true, Some("join.example:25565")), later).await.unwrap_err();
    assert_eq!(cancelled.code, "publication_consent_required");
}
