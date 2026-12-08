//! Solo protocol gates. Every active member may be the first world owner.
use sw_contracts::*;
use super::{ServiceContext, runtime_access::*, session::with_heartbeat_memberships};
use crate::{http_error::{HttpError, HttpResult}, realtime::{HeartbeatArgs, HostAuthorityArgs}, request::RequestContext, time::Instant};

pub fn require_v2(protocol: u32) -> HttpResult<()> {
    if protocol != 2 { return Err(HttpError::new(409, "hosting_protocol_required", "This world requires solo hosting protocol 2.")); }
    Ok(())
}

pub async fn require_world_protocol(svc: &ServiceContext, world_id: &str, expected: i64) -> HttpResult<()> {
    if svc.repository.world_hosting_protocol(world_id).await? != expected {
        return Err(HttpError::new(409, "hosting_protocol_mismatch", "This world uses a different hosting protocol. Use its matching client, or import a copy as a new world."));
    }
    Ok(())
}

pub async fn heartbeat(svc: &ServiceContext, ctx: &RequestContext, world_id: &str,
    request: &SoloHeartbeatRequest, now: Instant) -> HttpResult<SoloHeartbeatResponse> {
    require_v2(request.hosting_protocol)?;
    let actor = session_actor_of(svc, ctx, world_id).await?;
    require_active_membership(svc, ctx, world_id).await?;
    require_world_protocol(svc, world_id, 2).await?;
    let args = HeartbeatArgs { runtime_epoch: request.heartbeat.runtime_epoch,
        host_token: request.heartbeat.host_token.clone(), join_target: request.heartbeat.join_target.clone(),
        minecraft_version: request.heartbeat.minecraft_version.clone() };
    let ready = request.world_ready;
    let (status, negotiation) = svc.realtime.registry.call(world_id, move |c| Box::pin(async move {
        c.set_solo_protocol(true);
        let status = c.heartbeat_solo(&actor, &args, ready, now).await?;
        let negotiation = c.solo_negotiation(now).await?;
        Ok((status, negotiation))
    })).await?;
    Ok(SoloHeartbeatResponse { heartbeat: with_heartbeat_memberships(svc, world_id, status).await?, negotiation })
}

pub async fn consent_publication(svc: &ServiceContext, ctx: &RequestContext, world_id: &str,
    request: &SoloPublicationRequest, now: Instant) -> HttpResult<()> {
    require_active_membership(svc, ctx, world_id).await?;
    require_world_protocol(svc, world_id, 2).await?;
    super::compatibility::require_match(svc, world_id, Some(&request.compatibility)).await?;
    let actor = session_actor_of(svc, ctx, world_id).await?;
    let authority = HostAuthorityArgs { runtime_epoch: Some(request.runtime_epoch), host_token: Some(request.host_token.clone()) };
    let negotiation = request.negotiation_id.clone();
    svc.realtime.registry.call(world_id, move |c| Box::pin(async move {
        c.set_solo_protocol(true);
        c.consent_solo_publication(&actor, &authority, &negotiation, now).await
    })).await
}
