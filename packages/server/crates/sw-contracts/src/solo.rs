//! Solo ownership protocol v2. Ownership is distinct from network publication.
use serde::{Deserialize, Serialize};
use crate::*;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SoloCreateWorldRequest {
    #[serde(flatten)] pub compatible: CompatibleCreateWorldRequest,
    pub hosting_protocol: u32,
}
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SoloEnterSessionRequest {
    #[serde(flatten)] pub compatible: CompatibleEnterSessionRequest,
    pub hosting_protocol: u32,
}
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SoloObserveWaitingRequest {
    #[serde(flatten)] pub compatible: CompatibleObserveWaitingRequest,
    pub hosting_protocol: u32,
}
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SoloHeartbeatRequest {
    #[serde(flatten)] pub heartbeat: HeartbeatRequest,
    pub hosting_protocol: u32,
    #[serde(default)] pub world_ready: bool,
}
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SoloPublicationRequest {
    pub runtime_epoch: i64,
    pub host_token: String,
    pub negotiation_id: String,
    pub compatibility: CompatibilityProfile,
}
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SoloNegotiation {
    pub runtime_epoch: i64,
    pub negotiation_id: Option<String>,
    pub joiners: Vec<RoomPlayer>,
}
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SoloHeartbeatResponse {
    pub heartbeat: HostHeartbeatResponse,
    pub negotiation: SoloNegotiation,
}
