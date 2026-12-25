//! Waits for the whole body of a request, as long as the [`crate::deadline()`] of its route allows.

use axum::body::{Body, Bytes};
use axum::extract::{FromRequest, Request};
use axum::http::StatusCode;
use axum::middleware::Next;
use axum::response::{IntoResponse, Response};
use morpheus_core::DomainError;

use crate::error_handler::HttpError;

/// Keeps to the `DefaultBodyLimit` of the route.
pub async fn receive_body(request: Request, next: Next) -> Response {
    let (parts, body) = request.into_parts();
    let request = Request::from_parts(parts.clone(), body);
    match Bytes::from_request(request, &()).await {
        Ok(body) => next.run(Request::from_parts(parts, Body::from(body))).await,
        Err(rejection) if rejection.status() == StatusCode::PAYLOAD_TOO_LARGE => {
            HttpError::too_large().into_response()
        }
        Err(rejection) => {
            HttpError::Domain(DomainError::validation(rejection.body_text())).into_response()
        }
    }
}
