//! Bounded JSON extractors. Compatibility negotiation uses a smaller body budget.
use axum::extract::{FromRequest, Request};
use axum::http::StatusCode;
use sw_core::HttpError;
use crate::error::ApiError;

pub struct JsonBody<T>(pub T);
pub struct CompatibilityBody<T>(pub T);
const MAX_JSON_BODY: usize = 64 * 1024 * 1024;
const MAX_COMPATIBILITY_BODY: usize = 1024 * 1024;

async fn read_json<T: serde::de::DeserializeOwned>(req: Request, limit: usize) -> Result<T, ApiError> {
    let bytes = axum::body::to_bytes(req.into_body(), limit).await.map_err(|_| {
        ApiError(HttpError::new(StatusCode::BAD_REQUEST.as_u16(), "invalid_json", "Request body is invalid or too large."))
    })?;
    serde_json::from_slice::<T>(&bytes)
        .map_err(|_| ApiError(HttpError::new(400, "invalid_json", "Request body must be valid JSON.")))
}

impl<S, T> FromRequest<S> for JsonBody<T>
where S: Send + Sync, T: serde::de::DeserializeOwned {
    type Rejection = ApiError;
    async fn from_request(req: Request, _state: &S) -> Result<Self, Self::Rejection> {
        read_json(req, MAX_JSON_BODY).await.map(JsonBody)
    }
}

impl<S, T> FromRequest<S> for CompatibilityBody<T>
where S: Send + Sync, T: serde::de::DeserializeOwned {
    type Rejection = ApiError;
    async fn from_request(req: Request, _state: &S) -> Result<Self, Self::Rejection> {
        read_json(req, MAX_COMPATIBILITY_BODY).await.map(CompatibilityBody)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[tokio::test]
    async fn compatible_routes_reject_oversized_bodies_before_json_deserialization() {
        let req = Request::new(axum::body::Body::from(format!("\"{}\"", "x".repeat(MAX_COMPATIBILITY_BODY))));
        assert!(CompatibilityBody::<String>::from_request(req, &()).await.is_err());
        let req = Request::new(axum::body::Body::from("{\"format\":1}"));
        let parsed = CompatibilityBody::<serde_json::Value>::from_request(req, &()).await.unwrap();
        assert_eq!(parsed.0["format"], 1);
    }
}
