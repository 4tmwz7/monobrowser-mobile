//! The resources the engine can serve: scriptlets for `##+js(name, args...)` and redirect stand-ins for
//! `$redirect=name` / `$redirect-rule=name`. They are compiled into the library (no files to ship or download), and
//! given to every engine with `use_resources` (the serialized engine cache does not contain them).
//!
//! Licensing (see THIRD-PARTY-NOTICES.md):
//! - `resources/scriptlets/*` and `resources/redirects/*` are original MonoBrowser code (Apache-2.0). They implement the
//!   documented behaviour of the common uBlock Origin scriptlet / redirect names but contain no uBlock Origin code,
//!   because uBlock Origin's resources are GPLv3.
//! - `resources/brave/*` are copied unmodified from https://github.com/brave/adblock-resources (MPL-2.0, text in
//!   `resources/brave/LICENSE-MPL-2.0`; commit a86585bd603301d51f0719f66f9930c728d908d8). Three of them carry a
//!   third-party permissive licence stated in their own header (BSD, MIT).

use adblock::resources::{MimeType, PermissionMask, Resource, ResourceType};
use base64::Engine as _;
use base64::engine::general_purpose::STANDARD;

struct Spec {
    name: &'static str,
    aliases: &'static [&'static str],
    kind: Kind,
    dependencies: &'static [&'static str],
    content: &'static [u8],
}

#[derive(Clone, Copy)]
enum Kind {
    Js,
    Css,
    Html,
    Text,
    Json,
    Gif,
    Png,
    Mp3,
    Mp4,
    /// A JS function other resources depend on (never injected or redirected on its own).
    Fn,
    /// A scriptlet: injectable, but not usable as a `$redirect` resource.
    Template,
}

const JS: Kind = Kind::Js;
const TPL: Kind = Kind::Template;
const HELPERS: &[&str] = &["mono-helpers.fn"];

macro_rules! file {
    ($path:literal) => {
        include_bytes!(concat!("../resources/", $path)) as &[u8]
    };
}

/// Scriptlets: `function name(args...)` bodies; the engine calls them with the rule's arguments as strings.
const SCRIPTLETS: &[Spec] = &[
    Spec { name: "mono-helpers.fn", aliases: &[], kind: Kind::Fn, dependencies: &[], content: file!("scriptlets/mono-helpers.fn.js") },
    Spec { name: "abort-on-property-read.js", aliases: &["aopr.js"], kind: TPL, dependencies: HELPERS, content: file!("scriptlets/abort-on-property-read.js") },
    Spec { name: "abort-on-property-write.js", aliases: &["aopw.js"], kind: TPL, dependencies: HELPERS, content: file!("scriptlets/abort-on-property-write.js") },
    Spec {
        name: "abort-current-script.js",
        aliases: &["acs.js", "abort-current-inline-script.js", "acis.js"],
        kind: TPL,
        dependencies: HELPERS,
        content: file!("scriptlets/abort-current-script.js"),
    },
    Spec { name: "set-constant.js", aliases: &["set.js"], kind: TPL, dependencies: HELPERS, content: file!("scriptlets/set-constant.js") },
    Spec {
        name: "no-setTimeout-if.js",
        aliases: &["nostif.js", "setTimeout-defuser.js"],
        kind: TPL,
        dependencies: HELPERS,
        content: file!("scriptlets/no-setTimeout-if.js"),
    },
    Spec {
        name: "no-setInterval-if.js",
        aliases: &["nosiif.js", "setInterval-defuser.js"],
        kind: TPL,
        dependencies: HELPERS,
        content: file!("scriptlets/no-setInterval-if.js"),
    },
    Spec {
        name: "no-requestAnimationFrame-if.js",
        aliases: &["norafif.js", "requestAnimationFrame-defuser.js"],
        kind: TPL,
        dependencies: HELPERS,
        content: file!("scriptlets/no-requestAnimationFrame-if.js"),
    },
    Spec {
        name: "prevent-addEventListener.js",
        aliases: &["aeld.js", "addEventListener-defuser.js"],
        kind: TPL,
        dependencies: HELPERS,
        content: file!("scriptlets/prevent-addEventListener.js"),
    },
    Spec { name: "remove-attr.js", aliases: &["ra.js"], kind: TPL, dependencies: HELPERS, content: file!("scriptlets/remove-attr.js") },
    Spec { name: "remove-class.js", aliases: &["rc.js"], kind: TPL, dependencies: HELPERS, content: file!("scriptlets/remove-class.js") },
    Spec { name: "json-prune.js", aliases: &[], kind: TPL, dependencies: HELPERS, content: file!("scriptlets/json-prune.js") },
    Spec {
        name: "window-open-defuser.js",
        aliases: &["nowoif.js", "no-window-open-if.js"],
        kind: TPL,
        dependencies: HELPERS,
        content: file!("scriptlets/window-open-defuser.js"),
    },
    Spec { name: "no-fetch-if.js", aliases: &["nofetch.js"], kind: TPL, dependencies: HELPERS, content: file!("scriptlets/no-fetch-if.js") },
    Spec { name: "nowebrtc.js", aliases: &[], kind: TPL, dependencies: HELPERS, content: file!("scriptlets/nowebrtc.js") },
    // Brave's own resources (MPL-2.0), unmodified; plain scripts that run as they are.
    Spec { name: "brave-disable-pageview-api.js", aliases: &[], kind: JS, dependencies: &[], content: file!("brave/brave-disable-pageview-api.js") },
    Spec { name: "brave-video-bg-play.js", aliases: &[], kind: JS, dependencies: &[], content: file!("brave/brave-video-bg-play.js") },
    Spec { name: "brave-video-bg-play-update.js", aliases: &[], kind: JS, dependencies: &[], content: file!("brave/brave-video-bg-play-update.js") },
    Spec { name: "touch-fix.js", aliases: &[], kind: JS, dependencies: &[], content: file!("brave/touch-fix.js") },
];

/// Redirect stand-ins: what a blocked request is answered with when a rule says `$redirect=<name>`.
const REDIRECTS: &[Spec] = &[
    Spec { name: "noop.js", aliases: &["noopjs"], kind: Kind::Js, dependencies: &[], content: file!("redirects/noop.js") },
    Spec { name: "noop.css", aliases: &["noopcss"], kind: Kind::Css, dependencies: &[], content: file!("redirects/noop.css") },
    Spec { name: "noop.html", aliases: &["noopframe"], kind: Kind::Html, dependencies: &[], content: file!("redirects/noop.html") },
    Spec { name: "noop.txt", aliases: &["nooptext"], kind: Kind::Text, dependencies: &[], content: file!("redirects/noop.txt") },
    Spec { name: "noop.json", aliases: &["noopjson"], kind: Kind::Json, dependencies: &[], content: file!("redirects/noop.json") },
    Spec { name: "empty", aliases: &[], kind: Kind::Text, dependencies: &[], content: file!("redirects/empty") },
    Spec { name: "1x1.gif", aliases: &["1x1-transparent.gif"], kind: Kind::Gif, dependencies: &[], content: file!("redirects/1x1.gif") },
    Spec { name: "2x2.png", aliases: &["2x2-transparent.png"], kind: Kind::Png, dependencies: &[], content: file!("redirects/2x2.png") },
    Spec { name: "3x2.png", aliases: &["3x2-transparent.png"], kind: Kind::Png, dependencies: &[], content: file!("redirects/3x2.png") },
    Spec { name: "32x32.png", aliases: &["32x32-transparent.png"], kind: Kind::Png, dependencies: &[], content: file!("redirects/32x32.png") },
    Spec { name: "noop-0.1s.mp3", aliases: &["noopmp3-0.1s"], kind: Kind::Mp3, dependencies: &[], content: file!("redirects/noop-0.1s.mp3") },
    Spec { name: "noop-1s.mp4", aliases: &["noopmp4-1s"], kind: Kind::Mp4, dependencies: &[], content: file!("redirects/noop-1s.mp4") },
    Spec {
        name: "google-analytics_analytics.js",
        aliases: &["google-analytics.com/analytics.js"],
        kind: Kind::Js,
        dependencies: &[],
        content: file!("redirects/google-analytics_analytics.js"),
    },
    Spec {
        name: "google-analytics_ga.js",
        aliases: &["google-analytics.com/ga.js"],
        kind: Kind::Js,
        dependencies: &[],
        content: file!("redirects/google-analytics_ga.js"),
    },
    Spec {
        name: "googletagmanager_gtm.js",
        aliases: &["googletagmanager.com/gtm.js"],
        kind: Kind::Js,
        dependencies: &[],
        content: file!("redirects/googletagmanager_gtm.js"),
    },
    Spec {
        name: "googletagservices_gpt.js",
        aliases: &["googletagservices.com/gpt.js"],
        kind: Kind::Js,
        dependencies: &[],
        content: file!("redirects/googletagservices_gpt.js"),
    },
    Spec {
        name: "googlesyndication_adsbygoogle.js",
        aliases: &["googlesyndication.com/adsbygoogle.js"],
        kind: Kind::Js,
        dependencies: &[],
        content: file!("redirects/googlesyndication_adsbygoogle.js"),
    },
];

fn to_resource(spec: &Spec) -> Resource {
    Resource {
        name: spec.name.to_string(),
        aliases: spec.aliases.iter().map(|a| a.to_string()).collect(),
        kind: match spec.kind {
            Kind::Template => ResourceType::Template,
            Kind::Js => ResourceType::Mime(MimeType::ApplicationJavascript),
            Kind::Css => ResourceType::Mime(MimeType::TextCss),
            Kind::Html => ResourceType::Mime(MimeType::TextHtml),
            Kind::Text => ResourceType::Mime(MimeType::TextPlain),
            Kind::Json => ResourceType::Mime(MimeType::ApplicationJson),
            Kind::Gif => ResourceType::Mime(MimeType::ImageGif),
            Kind::Png => ResourceType::Mime(MimeType::ImagePng),
            Kind::Mp3 => ResourceType::Mime(MimeType::AudioMp3),
            Kind::Mp4 => ResourceType::Mime(MimeType::VideoMp4),
            Kind::Fn => ResourceType::Mime(MimeType::FnJavascript),
        },
        content: STANDARD.encode(spec.content),
        dependencies: spec.dependencies.iter().map(|d| d.to_string()).collect(),
        // Nothing here needs trust: a list can only use what is safe for any list (no cookies, no storage access).
        permission: PermissionMask::default(),
    }
}

/// Every bundled resource (scriptlets and redirects).
pub fn bundled() -> Vec<Resource> {
    SCRIPTLETS.iter().chain(REDIRECTS).map(to_resource).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;

    #[test]
    fn names_and_aliases_are_unique() {
        let mut seen = HashSet::new();
        for spec in SCRIPTLETS.iter().chain(REDIRECTS) {
            assert!(seen.insert(spec.name), "duplicate {}", spec.name);
            for alias in spec.aliases {
                assert!(seen.insert(alias), "duplicate alias {alias}");
            }
        }
    }

    #[test]
    fn function_style_scriptlets_start_with_their_function() {
        // The engine calls a scriptlet by function name only when the resource text starts with `function name(`.
        for spec in SCRIPTLETS.iter().filter(|s| s.name.ends_with(".js") && !s.dependencies.is_empty()) {
            let text = std::str::from_utf8(spec.content).unwrap();
            assert!(text.starts_with("function "), "{} does not start with a function", spec.name);
        }
    }

    #[test]
    fn all_dependencies_exist() {
        let names: HashSet<_> = SCRIPTLETS.iter().chain(REDIRECTS).map(|s| s.name).collect();
        for spec in SCRIPTLETS.iter().chain(REDIRECTS) {
            for dep in spec.dependencies {
                assert!(names.contains(dep), "{} depends on missing {dep}", spec.name);
            }
        }
    }
}
