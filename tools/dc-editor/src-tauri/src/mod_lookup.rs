use reqwest::{redirect::Policy, Client, RequestBuilder, Url};
use serde::Serialize;
use std::sync::OnceLock;
use std::time::Duration;

#[derive(Serialize)]
pub struct LookupResponse {
  status: u16,
  text: String,
}

#[derive(Default)]
struct Config<'a> {
  backend: &'a str,
  key: &'a str,
  mode: &'a str,
  header: &'a str,
  query: &'a str,
  edge: &'a str,
  edge_key: &'a str,
  curseforge_key: &'a str,
  index: &'a str,
}

impl Config<'static> {
  fn bundled() -> Self {
    Self {
      backend: option_env!("VITE_MOD_SEARCH_API_BASE").unwrap_or("").trim(),
      key: option_env!("DC_EDITOR_MOD_SEARCH_API_KEY")
        .unwrap_or("")
        .trim(),
      mode: option_env!("VITE_MOD_SEARCH_AUTH_MODE")
        .unwrap_or("")
        .trim(),
      header: option_env!("VITE_MOD_SEARCH_AUTH_HEADER")
        .unwrap_or("")
        .trim(),
      query: option_env!("VITE_MOD_SEARCH_AUTH_QUERY_PARAM")
        .unwrap_or("")
        .trim(),
      edge: option_env!("VITE_CF_EDGE_PROXY_BASE").unwrap_or("").trim(),
      edge_key: option_env!("DC_EDITOR_CF_EDGE_PROXY_KEY")
        .unwrap_or("")
        .trim(),
      curseforge_key: option_env!("DC_EDITOR_CURSEFORGE_API_KEY")
        .unwrap_or("")
        .trim(),
      index: option_env!("VITE_MOD_INDEX_URL").unwrap_or("").trim(),
    }
  }
}

fn route<'a>(url: &'a Url, base: &str) -> Option<&'a str> {
  let base = Url::parse(base).ok()?;
  if base.origin() != url.origin() {
    return None;
  }
  url
    .path()
    .strip_prefix(base.path().trim_end_matches('/'))?
    .strip_prefix('/')
}

fn curseforge_route(url: &Url, base: &str) -> bool {
  let Some(path) = route(url, base) else {
    return false;
  };
  let id = path.strip_suffix("/files").unwrap_or(path);
  path == "search" || (!id.is_empty() && id.bytes().all(|b| b.is_ascii_digit()))
}

fn catalog_route(url: &Url, post: bool) -> bool {
  let mr = route(url, "https://api.modrinth.com/v2")
    .or_else(|| route(url, "https://mod.mcimirror.top/modrinth/v2"));
  if post {
    return mr == Some("version_files")
      || matches!(
        route(url, "https://mod.mcimirror.top/translate"),
        Some("modrinth" | "curseforge")
      );
  }
  if let Some(path) = mr {
    return match path.split('/').collect::<Vec<_>>().as_slice() {
      ["search"] => true,
      ["project", id] | ["project", id, "version"] => {
        !id.is_empty()
          && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b"_-.".contains(&b))
      }
      _ => false,
    };
  }
  curseforge_route(url, "https://mod.mcimirror.top/curseforge/v1/mods")
}

impl Config<'_> {
  fn authenticate(&self, request: RequestBuilder) -> RequestBuilder {
    if self.key.is_empty() {
      return request;
    }
    let mode = self.mode.to_ascii_lowercase();
    match mode.as_str() {
      "bearer" | "auth" | "authorization" => {
        if self.key.to_ascii_lowercase().starts_with("bearer ") {
          request.header("Authorization", self.key)
        } else {
          request.bearer_auth(self.key)
        }
      }
      "query" | "query-param" | "query_param" => request.query(&[(
        if self.query.is_empty() {
          "api_key"
        } else {
          self.query
        },
        self.key,
      )]),
      "header" | "custom" | "custom-header" | "custom_header" | "" if !self.header.is_empty() => {
        request.header(self.header, self.key)
      }
      "" if !self.query.is_empty() => request.query(&[(self.query, self.key)]),
      _ => request.header("X-API-Key", self.key),
    }
  }

  fn request(&self, client: &Client, raw: &str, body: String) -> Result<RequestBuilder, String> {
    let url = Url::parse(raw).map_err(|_| "Invalid lookup URL")?;
    let local = matches!(url.host_str(), Some("127.0.0.1" | "[::1]" | "localhost"));
    if !(url.scheme() == "https" || (local && url.scheme() == "http"))
      || !url.username().is_empty()
      || url.password().is_some()
      || url.fragment().is_some()
    {
      return Err("Invalid lookup origin".into());
    }
    let post = !body.is_empty();
    let request = if post {
      client
        .post(url.clone())
        .header("Content-Type", "application/json")
        .body(body)
    } else {
      client.get(url.clone())
    };
    match (route(&url, self.backend), post) {
      (Some("v1/search" | "v1/versions"), false) | (Some("v1/resolve"), true) => {
        return Ok(self.authenticate(request));
      }
      _ => {}
    }
    if !post
      && matches!(
        route(&url, self.edge),
        Some("api/cf/search" | "api/cf/bundle")
      )
    {
      return Ok(if self.edge_key.is_empty() {
        request
      } else {
        request.header("x-api-key", self.edge_key)
      });
    }
    if !post
      && !self.curseforge_key.is_empty()
      && curseforge_route(&url, "https://api.curseforge.com/v1/mods")
    {
      return Ok(request.header("x-api-key", self.curseforge_key));
    }
    if (!post && raw == self.index) || catalog_route(&url, post) {
      return Ok(request);
    }
    Err("Unsupported lookup route".into())
  }
}

#[tauri::command]
pub async fn mod_lookup(url: String, body: String) -> Result<LookupResponse, String> {
  static HTTP: OnceLock<Result<Client, String>> = OnceLock::new();
  let client = HTTP
    .get_or_init(|| {
      Client::builder()
        .user_agent("DLC-Manager-DC-Editor/1.0")
        .connect_timeout(Duration::from_secs(4))
        .timeout(Duration::from_secs(10))
        .redirect(Policy::none())
        .build()
        .map_err(|err| err.to_string())
    })
    .as_ref()
    .map_err(Clone::clone)?;
  let response = Config::bundled()
    .request(client, &url, body)?
    .send()
    .await
    .map_err(|err| err.without_url().to_string())?;
  let status = response.status().as_u16();
  let text = response
    .text()
    .await
    .map_err(|err| err.without_url().to_string())?;
  Ok(LookupResponse { status, text })
}

#[cfg(test)]
mod tests {
  use super::*;

  #[test]
  fn build_settings_match_the_environment() {
    let cfg = Config::bundled();
    for (name, value) in [
      ("VITE_MOD_SEARCH_API_BASE", cfg.backend),
      ("DC_EDITOR_MOD_SEARCH_API_KEY", cfg.key),
      ("DC_EDITOR_CURSEFORGE_API_KEY", cfg.curseforge_key),
      ("DC_EDITOR_CF_EDGE_PROXY_KEY", cfg.edge_key),
      ("VITE_MOD_INDEX_URL", cfg.index),
    ] {
      assert!(std::env::var(name).unwrap_or_default().trim() == value, "{name}");
    }
  }

  #[test]
  fn backend_auth_modes_preserve_search_parameters() {
    let client = Client::new();
    for (mode, header, value) in [
      ("x-api-key", "x-api-key", "test"),
      ("bearer", "authorization", "Bearer test"),
      ("custom-header", "x-custom", "test"),
      ("query", "", ""),
    ] {
      let cfg = Config {
        backend: "https://example.org",
        key: "test",
        mode,
        header: "x-custom",
        query: "token",
        ..Config::default()
      };
      let request = cfg
        .request(&client, "https://example.org/v1/search?q=a", String::new())
        .unwrap()
        .build()
        .unwrap();
      if mode == "query" {
        assert_eq!(request.url().query(), Some("q=a&token=test"));
        assert!(request.headers().is_empty());
      } else {
        assert_eq!(request.url().query(), Some("q=a"));
        assert_eq!(request.headers()[header], value);
      }
    }
  }

  #[test]
  fn credentials_stay_on_the_configured_routes() {
    let cfg = Config {
      backend: "https://example.org/api/",
      key: "test",
      mode: "bearer",
      edge: "https://example.org/proxy",
      edge_key: "edge",
      curseforge_key: "desktop",
      ..Config::default()
    };
    let client = Client::new();
    let get = |url| {
      cfg
        .request(&client, url, String::new())
        .unwrap()
        .build()
        .unwrap()
    };
    assert_eq!(
      get("https://example.org/api/v1/search?q=abc").headers()["authorization"],
      "Bearer test"
    );
    assert_eq!(
      get("https://example.org/proxy/api/cf/search").headers()["x-api-key"],
      "edge"
    );
    assert_eq!(
      get("https://api.curseforge.com/v1/mods/42/files").headers()["x-api-key"],
      "desktop"
    );
    assert!(get("https://api.modrinth.com/v2/project/test/version")
      .headers()
      .is_empty());
    assert!(get("https://mod.mcimirror.top/curseforge/v1/mods/42/files")
      .headers()
      .is_empty());
    for bad in [
      "https://example.org.evil/api/v1/search",
      "https://example.org/api/v1/resolve",
      "https://example.org/api/../v1/search",
      "https://api.modrinth.com/v2/user/private",
      "https://api.curseforge.com/v1/mods/42/files/3/download-url",
    ] {
      assert!(cfg.request(&client, bad, String::new()).is_err());
    }
  }
}
