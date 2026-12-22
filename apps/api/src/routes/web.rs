//! The files of the web app (`apps/web`), from the same origin as the API.

use std::path::Path;

use axum::Router;
use axum::http::header::{CACHE_CONTROL, CONTENT_SECURITY_POLICY};
use axum::http::{HeaderValue, StatusCode};
use axum::response::Response;
use axum::routing::any;
use morpheus_middleware::not_found;
use tower_http::services::{ServeDir, ServeFile};
use tower_http::set_header::SetResponseHeaderLayer;

/// Everything comes from this server and goes to it. The sign-in runs WebAssembly.
const POLICY: &str = "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; \
    style-src 'self'; font-src 'self'; img-src 'self'; manifest-src 'self'; connect-src 'self'; \
    base-uri 'none'; form-action 'none'; frame-ancestors 'none'";

/// Answers everything that is not a route of the API. The app reads unknown paths itself, except
/// for those that look like a mistyped route.
pub fn router(dir: &Path) -> Router {
    // The name of each of these files changes with its content.
    let assets = Router::new()
        .fallback_service(ServeDir::new(dir.join("static")))
        .layer(cache("public, max-age=31536000, immutable"));
    let pages = Router::new()
        .fallback_service(ServeDir::new(dir).fallback(ServeFile::new(dir.join("index.html"))))
        .layer(SetResponseHeaderLayer::if_not_present(
            CONTENT_SECURITY_POLICY,
            HeaderValue::from_static(POLICY),
        ))
        .layer(cache("no-cache"));
    pages
        .nest("/static", assets)
        // Assistants look here for ways to sign in that this server does not have.
        .route("/.well-known/{*path}", any(not_found))
        .route("/api/{*path}", any(not_found))
}

/// Failures keep the default, so that no browser remembers them.
fn cache(
    value: &'static str,
) -> SetResponseHeaderLayer<impl Fn(&Response) -> Option<HeaderValue> + Clone> {
    SetResponseHeaderLayer::if_not_present(CACHE_CONTROL, move |response: &Response| {
        (response.status().is_success() || response.status() == StatusCode::NOT_MODIFIED)
            .then(|| HeaderValue::from_static(value))
    })
}

#[cfg(test)]
mod tests {
    use std::fs;

    use super::*;
    use crate::helpers::testing::{TestResponse, app_with, config, get};

    async fn visit(uri: &str) -> TestResponse {
        let dir = std::env::temp_dir().join(format!("morpheus-web-{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(dir.join("static")).expect("folder");
        fs::write(dir.join("index.html"), "<title>Morpheus</title>").expect("page");
        fs::write(dir.join("static/app.1a2b.js"), "start()").expect("script");
        let mut config = config();
        config.web_dir = Some(dir.clone());
        let response = get(app_with(config).await, uri).await;
        fs::remove_dir_all(dir).expect("removed");
        response
    }

    #[tokio::test]
    async fn every_page_is_the_app() {
        for uri in ["/", "/nights/1?days=30"] {
            let page = visit(uri).await;
            assert_eq!(page.status, StatusCode::OK, "{uri}");
            assert_eq!(page.text, "<title>Morpheus</title>");
            assert_eq!(page.headers[CACHE_CONTROL], "no-cache");
            assert_eq!(page.headers[CONTENT_SECURITY_POLICY], POLICY);
            assert_eq!(page.headers["x-content-type-options"], "nosniff");
        }
    }

    #[tokio::test]
    async fn files_with_a_hash_in_their_name_are_kept() {
        let script = visit("/static/app.1a2b.js").await;
        assert_eq!(script.text, "start()");
        assert_eq!(
            script.headers[CACHE_CONTROL],
            "public, max-age=31536000, immutable"
        );
        let missing = visit("/static/app.old.js").await;
        assert_eq!(missing.status, StatusCode::NOT_FOUND);
        assert_eq!(missing.headers[CACHE_CONTROL], "no-store");
    }

    #[tokio::test]
    async fn the_api_still_answers_as_an_api() {
        let missing = visit("/api/v1/dreams").await;
        assert_eq!(missing.status, StatusCode::NOT_FOUND);
        assert_eq!(missing.body["code"], "NOT_FOUND");
        assert_eq!(missing.headers[CACHE_CONTROL], "no-store");
        assert_eq!(visit("/health").await.status, StatusCode::OK);
        let guarded = visit("/api/v1/account").await;
        assert_eq!(guarded.status, StatusCode::UNAUTHORIZED);
    }
}
