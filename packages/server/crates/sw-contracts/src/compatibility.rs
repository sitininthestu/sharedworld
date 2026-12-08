//! Strict fork protocol v1. These inventories are compatibility claims, not remote attestation.
use std::collections::BTreeMap;
use serde::{Deserialize, Serialize};
use crate::{CreateWorldRequest, EnterSessionRequest, FinalizeSnapshotRequest, ObserveWaitingRequest};

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct CompatibilityProfile {
    pub format: u32,
    pub minecraft_version: String,
    pub loader: String,
    pub loader_version: String,
    pub mods: BTreeMap<String, String>,
    pub config_hashes: BTreeMap<String, String>,
}

impl CompatibilityProfile {
    pub fn validate(&self) -> Result<(), &'static str> {
        let text = |s: &str| !s.trim().is_empty() && s.len() <= 128
            && s.bytes().all(|b| (32..=126).contains(&b));
        if self.format != 1 || !["fabric", "forge", "neoforge"].contains(&self.loader.as_str())
            || !text(&self.minecraft_version) || !text(&self.loader_version) {
            return Err("Unsupported or incomplete modpack compatibility profile.");
        }
        if self.mods.len() > 4096 || self.config_hashes.len() > 4096 {
            return Err("Modpack compatibility inventory is too large.");
        }
        let mut bytes = self.minecraft_version.len() + self.loader.len() + self.loader_version.len();
        for (id, version) in &self.mods {
            if id.is_empty() || id.len() > 128 || !id.bytes().all(|b| b.is_ascii_lowercase()
                || b.is_ascii_digit() || b"_.-".contains(&b)) || !text(version) {
                return Err("Invalid mod version metadata.");
            }
            bytes += id.len() + version.len();
        }
        for (path, hash) in &self.config_hashes {
            if !valid_config_path(path) || hash.len() != 64
                || !hash.bytes().all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b)) {
                return Err("Invalid config fingerprint.");
            }
            bytes += path.len() + hash.len();
        }
        if bytes > 262_144 { return Err("Modpack compatibility profile is too large."); }
        Ok(())
    }

    /// Bounded human-readable differences; never include config contents or hashes.
    pub fn differences(&self, actual: &Self) -> Vec<String> {
        let mut reasons = Vec::new();
        if self.minecraft_version != actual.minecraft_version { reasons.push(format!("Minecraft: requires {}; found {}", self.minecraft_version, actual.minecraft_version)); }
        if self.loader != actual.loader { reasons.push(format!("loader: requires {}; found {}", self.loader, actual.loader)); }
        if self.loader_version != actual.loader_version { reasons.push(format!("loader version: requires {}; found {}", self.loader_version, actual.loader_version)); }
        for (kind, expected, offered) in [("mod", &self.mods, &actual.mods), ("config", &self.config_hashes, &actual.config_hashes)] {
            for (key, value) in expected {
                if reasons.len() >= 12 { break; }
                match offered.get(key) {
                    None if kind == "mod" => reasons.push(format!("missing mod: {key} (requires {value})")),
                    None => reasons.push(format!("missing {kind}: {key}")),
                    Some(found) if found != value && kind == "mod" => reasons.push(format!("different mod: {key} (requires {value}; found {found})")),
                    Some(found) if found != value => reasons.push(format!("different {kind}: {key}")),
                    _ => {},
                }
            }
            for key in offered.keys() {
                if reasons.len() >= 12 { break; }
                if !expected.contains_key(key) { reasons.push(format!("extra {kind}: {key}")); }
            }
        }
        reasons
    }
}

fn valid_config_path(path: &str) -> bool {
    !path.is_empty() && path.len() <= 512
        && path.bytes().all(|b| (32..=126).contains(&b) && !b"\\:<>\"|?*".contains(&b))
        && path.split('/').all(|part| !part.is_empty() && part != "." && part != "..")
}

// Separate routes prevent old servers from silently ignoring a new profile field.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct CompatibleCreateWorldRequest {
    #[serde(flatten)] pub world: CreateWorldRequest,
    pub compatibility: CompatibilityProfile,
}
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct CompatibleEnterSessionRequest {
    #[serde(flatten)] pub session: EnterSessionRequest,
    pub compatibility: CompatibilityProfile,
}
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct CompatibleObserveWaitingRequest {
    #[serde(flatten)] pub waiting: ObserveWaitingRequest,
    pub compatibility: CompatibilityProfile,
}
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct CompatibleFinalizeSnapshotRequest {
    #[serde(flatten)] pub snapshot: FinalizeSnapshotRequest,
    pub compatibility: CompatibilityProfile,
}

#[cfg(test)]
mod tests {
    use super::*;
    fn profile() -> CompatibilityProfile {
        CompatibilityProfile { format: 1, minecraft_version: "1.21.11".into(), loader: "fabric".into(),
            loader_version: "0.18.2".into(), mods: BTreeMap::from([("example".into(), "1.0".into())]),
            config_hashes: BTreeMap::from([("example.toml".into(), "a".repeat(64))]) }
    }
    #[test]
    fn exact_contract_and_bounded_differences() {
        let expected = profile();
        expected.validate().unwrap();
        assert!(expected.differences(&expected).is_empty());
        let mut changed = expected.clone();
        changed.mods.insert("example".into(), "2.0".into());
        changed.config_hashes.clear();
        assert_eq!(expected.differences(&changed), ["different mod: example (requires 1.0; found 2.0)", "missing config: example.toml"]);
        for i in 0..100 { changed.mods.insert(format!("extra{i}"), "1".into()); }
        assert_eq!(expected.differences(&changed).len(), 12);
    }
    #[test]
    fn missing_unknown_and_malformed_fields_fail_closed() {
        assert!(serde_json::from_str::<CompatibilityProfile>(r#"{}"#).is_err());
        let mut invalid = profile();
        invalid.format = 2;
        assert!(invalid.validate().is_err());
        invalid = profile();
        invalid.config_hashes.insert("../secret".into(), "a".repeat(64));
        assert!(invalid.validate().is_err());
        invalid = profile();
        invalid.mods.insert("mod".into(), "\n".into());
        assert!(invalid.validate().is_err());
    }
    #[test]
    fn new_route_body_preserves_old_request_fields() {
        let body = serde_json::json!({"name":"Our World", "compatibility":profile()});
        let parsed: CompatibleCreateWorldRequest = serde_json::from_value(body).unwrap();
        assert_eq!(parsed.world.name, Some(serde_json::json!("Our World")));
        assert_eq!(parsed.compatibility, profile());
        assert!(serde_json::from_str::<CompatibleEnterSessionRequest>(r#"{}"#).is_err());
    }
}
