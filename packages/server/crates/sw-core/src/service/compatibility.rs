//! Authoritative compatibility boundary. Profiles are fixed before the first assignment.
use sw_contracts::CompatibilityProfile;
use super::ServiceContext;
use crate::http_error::{HttpError, HttpResult};

pub fn validate(profile: &CompatibilityProfile) -> HttpResult<()> {
    profile.validate().map_err(|message| HttpError::new(400, "invalid_compatibility_profile", message))
}

pub async fn require_match(svc: &ServiceContext, world_id: &str, offered: Option<&CompatibilityProfile>) -> HttpResult<()> {
    let stored = svc.repository.get_world_compatibility_json(world_id).await?;
    let Some(json) = stored else {
        return if offered.is_some() {
            Err(HttpError::new(409, "compatibility_unconfigured", "This world has no verified modpack baseline. Import a copy as a new shared world with this fork."))
        } else { Ok(()) };
    };
    let expected: CompatibilityProfile = serde_json::from_str(&json)
        .map_err(|_| HttpError::new(500, "invalid_world_compatibility", "This world's modpack baseline could not be verified."))?;
    expected.validate().map_err(|_| HttpError::new(500, "invalid_world_compatibility", "This world's modpack baseline could not be verified."))?;
    let offered = offered.ok_or_else(|| HttpError::new(409, "compatibility_profile_required", "This world requires a compatible SharedWorld fork client with an exact modpack profile."))?;
    validate(offered)?;
    if expected != *offered {
        return Err(HttpError::new(409, "modpack_mismatch", format!("Modpack mismatch: {}.", expected.differences(offered).join("; "))));
    }
    Ok(())
}
