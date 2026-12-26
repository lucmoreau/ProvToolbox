//! A folder of files that the server delivers, read only: the pages, and what they load.

use crate::http::{Request, Response};
use crate::issuer::encoded;
use std::path::{Path, PathBuf};
use std::time::UNIX_EPOCH;

pub struct Pages {
    folder: PathBuf,
}

fn media_type(file: &Path) -> &'static str {
    match file.extension().and_then(|e| e.to_str()).unwrap_or("").to_ascii_lowercase().as_str() {
        "html" | "htm" => "text/html; charset=utf-8",
        "js" | "mjs" => "text/javascript; charset=utf-8",
        "css" => "text/css; charset=utf-8",
        "json" | "map" => "application/json",
        "jsonld" => "application/ld+json",
        "csv" => "text/csv; charset=utf-8",
        "txt" | "md" | "provn" => "text/plain; charset=utf-8",
        "svg" => "image/svg+xml",
        "png" => "image/png",
        "jpg" | "jpeg" => "image/jpeg",
        "gif" => "image/gif",
        "webp" => "image/webp",
        "ico" => "image/x-icon",
        "woff" => "font/woff",
        "woff2" => "font/woff2",
        "ttf" => "font/ttf",
        "eot" => "application/vnd.ms-fontobject",
        "pdf" => "application/pdf",
        _ => "application/octet-stream",
    }
}

fn nothing() -> Response {
    Response::text(404, "not found")
}

impl Pages {
    pub fn new(folder: &str) -> Result<Pages, String> {
        let found = std::fs::canonicalize(folder).map_err(|e| format!("the pages {folder}: {e}"))?;
        if !found.is_dir() {
            return Err(format!("the pages {folder}: not a folder"));
        }
        Ok(Pages { folder: found })
    }

    /// The file at this path under the folder, its names decoded; `context` is what comes before it in an address.
    pub async fn answer(&self, request: &Request, context: &str, names: &[&str]) -> Response {
        if request.method != "GET" && request.method != "HEAD" {
            return Response::text(405, "this method is not one of this address");
        }
        // (a name that starts with a dot is of what is not for others, or of the folder above)
        if names.iter().any(|name| name.starts_with('.') || name.contains(['/', '\\', '\0'])) {
            return nothing();
        }
        let folder = self.folder.clone();
        let asked = names.iter().fold(folder.clone(), |path, name| path.join(name));
        let slash = request.target.split('?').next().is_some_and(|path| path.ends_with('/'));
        let above = format!("{context}{}/", names.iter().map(|name| format!("/{}", encoded(name))).collect::<String>());
        let known = request.header("if-none-match").map(str::to_string);
        tokio::task::spawn_blocking(move || {
            // where it is in truth: a link does not lead out of the folder
            let Some(mut file) = std::fs::canonicalize(&asked).ok().filter(|file| file.starts_with(&folder)) else { return nothing() };
            if file.is_dir() {
                match std::fs::canonicalize(file.join("index.html")).ok().filter(|index| index.starts_with(&folder) && index.is_file()) {
                    // (so that the addresses that the page writes are under it)
                    Some(_) if !slash => return Response::text(302, "").header("Location", &above),
                    Some(index) => file = index,
                    None => return nothing(),
                }
            } else if slash {
                return nothing();
            }
            // (the type is that of the name asked, not of what a link leads to)
            let kind = if asked.is_dir() { file.clone() } else { asked.clone() };
            let Ok(about) = std::fs::metadata(&file) else { return nothing() };
            if !about.is_file() {
                return nothing();
            }
            let changed = about.modified().ok().and_then(|at| at.duration_since(UNIX_EPOCH).ok()).map_or(0, |d| d.as_nanos());
            let tag = format!("\"{changed:x}-{:x}\"", about.len());
            if known.is_some_and(|known| known.split(',').any(|k| k.trim().trim_start_matches("W/") == tag)) {
                return Response::text(304, "").header("ETag", &tag);
            }
            match std::fs::read(&file) {
                Ok(bytes) => Response::new(200, media_type(&kind), bytes).header("ETag", &tag),
                Err(e) => {
                    log::warn!("a page could not be read: {e}");
                    nothing()
                }
            }
        })
        .await
        .unwrap_or_else(|_| Response::text(500, "the page could not be read"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn the_files_of_a_folder_and_no_other() {
        let root = std::env::temp_dir().join(format!("provstore-pages-{}", std::process::id()));
        let folder = root.join("pages");
        std::fs::create_dir_all(folder.join("lib/deep")).unwrap();
        for (name, text) in [("pages/index.html", "first"), ("pages/a b.js", "script"), ("pages/.hidden", "no"), ("pages/lib/index.html", "lib"), ("pages/lib/deep/x.css", "css"), ("secret.txt", "no")] {
            std::fs::write(root.join(name), text).unwrap();
        }
        let _ = std::os::unix::fs::symlink(root.join("secret.txt"), folder.join("out.txt"));
        let _ = std::os::unix::fs::symlink(folder.join("index.html"), folder.join("within.html"));
        let pages = Pages::new(folder.to_str().unwrap()).unwrap();
        let ask = |method: &str, target: &str, headers: Vec<(String, String)>| {
            let (request, pages) = (Request { method: method.into(), target: target.into(), headers, body: Vec::new() }, &pages);
            async move {
                let names: Vec<String> = request.target.trim_start_matches("/x").split('/').filter(|s| !s.is_empty()).map(crate::http::percent_decoded).collect();
                let answer = pages.answer(&request, "/x", &names.iter().map(String::as_str).collect::<Vec<_>>()).await;
                let header = |name: &str| answer.headers.iter().find(|(n, _)| n == name).map(|(_, v)| v.clone()).unwrap_or_default();
                (answer.status, header("Content-Type"), header("Location"), header("ETag"), String::from_utf8(answer.body.clone()).unwrap())
            }
        };
        for (target, kind, text) in [("/x/", "text/html; charset=utf-8", "first"), ("/x/a%20b.js", "text/javascript; charset=utf-8", "script"), ("/x/lib/", "text/html; charset=utf-8", "lib"), ("/x/lib/deep/x.css", "text/css; charset=utf-8", "css"), ("/x/within.html", "text/html; charset=utf-8", "first")] {
            let (status, said, _, _, body) = ask("GET", target, vec![]).await;
            assert_eq!((status, said.as_str(), body.as_str()), (200, kind, text), "{target}");
        }
        for target in ["/x/../secret.txt", "/x/%2e%2e/secret.txt", "/x/..%2fsecret.txt", "/x/lib/%2e%2e/%2e%2e/secret.txt", "/x/out.txt", "/x/.hidden", "/x/%2ehidden", "/x/lib/deep/", "/x/lib/deep", "/x/nothing", "/x/index.html/", "/x/a%00b", "/x/%5c..%5csecret.txt"] {
            assert_eq!(ask("GET", target, vec![]).await.0, 404, "{target}");
        }
        // a folder is asked with its slash; and the address is this server's, however it was written
        assert_eq!(ask("GET", "/x/lib", vec![]).await.2, "/x/lib/");
        assert_eq!(ask("GET", "/x//lib", vec![]).await.2, "/x/lib/");
        // what has not changed is not sent again
        let tag = ask("GET", "/x/", vec![]).await.3;
        let again = ask("GET", "/x/", vec![("if-none-match".into(), format!("\"other\", W/{tag}"))]).await;
        assert_eq!((again.0, again.4.as_str()), (304, ""));
        assert_eq!(ask("POST", "/x/", vec![]).await.0, 405);
        assert!(Pages::new(folder.join("index.html").to_str().unwrap()).is_err() && Pages::new("/nowhere/pages").is_err());
        for file in ["pages/lib/deep/x.css", "pages/lib/index.html", "pages/index.html", "pages/a b.js", "pages/.hidden", "pages/out.txt", "pages/within.html", "secret.txt"] {
            let _ = std::fs::remove_file(root.join(file));
        }
        for directory in ["pages/lib/deep", "pages/lib", "pages", ""] {
            let _ = std::fs::remove_dir(root.join(directory));
        }
    }
}
