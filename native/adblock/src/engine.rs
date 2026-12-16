//! Thin, JNI-free wrapper around `adblock::Engine`. Everything testable on the host lives here.

use adblock::cosmetic_filter_cache::ProceduralOrActionFilter;
use adblock::filters::cosmetic::CosmeticFilterAction;
use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::Engine;
use std::collections::{HashSet, VecDeque};
use std::fs;
use std::io::Write;
use std::path::Path;
use std::sync::{Arc, RwLock};

const COSMETIC_CACHE_CAP: usize = 64;

/// Cached per-URL cosmetic metadata used by `generic_css` without re-invoking
/// `Engine::url_cosmetic_resources` (which acquires `Blocker`'s global regex mutex and allocates
/// full selector sets + scriptlets on every call).
struct CosmeticMeta {
    generichide: bool,
    exceptions: HashSet<String>,
}

/// Everything a frame needs at document start, computed in a single `url_cosmetic_resources` pass.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CosmeticStart {
    pub generichide: bool,
    pub injected_script: String,
    pub css: String,
}

impl CosmeticStart {
    /// Compact wire format for JNI / WebView JS bridge: `"<0|1>:<utf16_script_len>:<script><css>"`.
    /// UTF-16 code unit count matches JavaScript `String.prototype.slice`.
    pub fn encode(&self) -> String {
        let g = if self.generichide { '1' } else { '0' };
        let script_u16_len = self.injected_script.encode_utf16().count();
        let mut out = String::with_capacity(self.injected_script.len() + self.css.len() + 16);
        use std::fmt::Write as _;
        let _ = write!(out, "{g}:{script_u16_len}:");
        out.push_str(&self.injected_script);
        out.push_str(&self.css);
        out
    }
}

/// MonoBrowser's own fixes, appended to the downloaded lists whenever an engine is built. Bump
/// `FilterLists.SET_VERSION` (Kotlin) after changing this: it names the serialized engine cache.
pub const BUILTIN_RULES: &str = "\
! Reddit leaves `rpl-scroll-lock` (overflow:hidden) on <body> after EasyList Cookie hides the consent sheet.
reddit.com##body.rpl-scroll-lock:has(#data-protection-consent-sheet[open]):style(overflow: visible !important)
";

fn add_lists<I: IntoIterator<Item = String>>(lists: I) -> FilterSet {
    let mut set = FilterSet::new(false);
    for text in lists {
        set.add_filter_list(text, ParseOptions::default());
    }
    set.add_filter_list(BUILTIN_RULES.to_string(), ParseOptions::default());
    set
}

/// What to do with a request.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Verdict {
    Allow,
    /// Answer with an empty response.
    Block,
    /// Answer with this resource (`$redirect` / `$redirect-rule`): a `data:<mime>;base64,<content>` URL.
    Redirect(String),
}

pub struct MonoEngine {
    engine: Engine,
    cosmetic_cache: RwLock<VecDeque<(String, Arc<CosmeticMeta>)>>,
}

fn new_engine(set: FilterSet) -> Engine {
    let mut engine = Engine::new_with_filter_set(set);
    engine.use_resources(crate::resources::bundled());
    engine
}

fn cache_key(page_url: &str) -> &str {
    page_url.split('#').next().unwrap_or(page_url)
}

impl MonoEngine {
    fn wrap(engine: Engine) -> Self {
        Self { engine, cosmetic_cache: RwLock::new(VecDeque::with_capacity(COSMETIC_CACHE_CAP)) }
    }

    /// Builds an engine from raw filter list texts (EasyList / uBlock syntax).
    pub fn from_list_texts<I: IntoIterator<Item = String>>(lists: I) -> Self {
        Self::wrap(new_engine(add_lists(lists)))
    }

    /// Builds an engine from list files, streaming one file at a time into `FilterSet` so raw list
    /// texts are never all held in memory at once. Unreadable files are skipped; returns the engine
    /// and the number of lists that were actually loaded.
    pub fn from_files<P: AsRef<Path>>(paths: &[P]) -> (Self, usize) {
        let mut set = FilterSet::new(false);
        let mut loaded = 0usize;
        for path in paths {
            match fs::read(path.as_ref()) {
                Ok(bytes) => {
                    let text = match String::from_utf8(bytes) {
                        Ok(s) => s,
                        Err(e) => String::from_utf8_lossy(e.as_bytes()).into_owned(),
                    };
                    set.add_filter_list(text, ParseOptions::default());
                    loaded += 1;
                }
                Err(e) => log::warn!("skipping list {}: {e}", path.as_ref().display()),
            }
        }
        set.add_filter_list(BUILTIN_RULES.to_string(), ParseOptions::default());
        (Self::wrap(new_engine(set)), loaded)
    }

    /// Serializes to `path` atomically (temp file + rename).
    pub fn save(&self, path: &Path) -> std::io::Result<()> {
        let data = self.engine.serialize();
        let tmp = path.with_extension("tmp");
        {
            let mut f = fs::File::create(&tmp)?;
            f.write_all(&data)?;
            f.sync_all()?;
        }
        fs::rename(&tmp, path)
    }

    pub fn load(path: &Path) -> Result<Self, String> {
        let mut engine = Engine::default();
        #[cfg(any(target_os = "linux", target_os = "android"))]
        {
            match ReadOnlyMap::open(path) {
                Ok(Some(map)) => {
                    engine.deserialize(map.as_slice()).map_err(|e| format!("{e:?}"))?;
                    // `map` drops and unmaps immediately before bundled resources are attached.
                }
                Ok(None) => {
                    let data = fs::read(path).map_err(|e| e.to_string())?;
                    engine.deserialize(&data).map_err(|e| format!("{e:?}"))?;
                }
                Err(e) => return Err(e.to_string()),
            }
        }
        #[cfg(not(any(target_os = "linux", target_os = "android")))]
        {
            let data = fs::read(path).map_err(|e| e.to_string())?;
            engine.deserialize(&data).map_err(|e| format!("{e:?}"))?;
        }
        // Resources are not part of the serialized form.
        engine.use_resources(crate::resources::bundled());
        Ok(Self::wrap(engine))
    }

    fn cache_get(&self, key: &str) -> Option<Arc<CosmeticMeta>> {
        let guard = self.cosmetic_cache.read().ok()?;
        guard.iter().rev().find(|(k, _)| k == key).map(|(_, v)| Arc::clone(v))
    }

    fn cache_put(&self, key: &str, meta: Arc<CosmeticMeta>) {
        if let Ok(mut guard) = self.cosmetic_cache.write() {
            if let Some(pos) = guard.iter().position(|(k, _)| k == key) {
                guard.remove(pos);
            } else if guard.len() >= COSMETIC_CACHE_CAP {
                guard.pop_front();
            }
            guard.push_back((key.to_owned(), meta));
        }
    }

    /// True when the request should be blocked (or redirected). `@@` exceptions and `$important` are
    /// handled by the engine; first/third-party is derived from `source_url` (the page URL).
    pub fn check(&self, url: &str, source_url: &str, request_type: &str) -> bool {
        self.verdict(url, source_url, request_type) != Verdict::Allow
    }

    /// Like [`check`](Self::check), but a blocked request that has a `$redirect` / `$redirect-rule`
    /// resource gets it as [`Verdict::Redirect`]. A redirect never applies to a request that is not
    /// blocked (`redirect-rule` only rewrites what another rule blocks).
    pub fn verdict(&self, url: &str, source_url: &str, request_type: &str) -> Verdict {
        let Ok(req) = Request::new(url, source_url, request_type, "GET") else { return Verdict::Allow };
        let result = self.engine.check_network_request(&req);
        if !result.should_block() {
            return Verdict::Allow;
        }
        match result.redirect {
            Some(data_url) => Verdict::Redirect(data_url),
            None => Verdict::Block,
        }
    }

    /// Single-pass document-start cosmetic payload (scriptlets + hostname CSS + generichide flag),
    /// populating the per-URL cache so subsequent `generic_css` batches avoid `url_cosmetic_resources`.
    pub fn cosmetic_start(&self, page_url: &str) -> CosmeticStart {
        let res = self.engine.url_cosmetic_resources(page_url);
        let mut css = selectors_to_css(res.hide_selectors.iter().map(String::as_str));
        css.push_str(&style_actions_to_css(res.procedural_actions.iter().map(String::as_str)));
        let generichide = res.generichide;
        let injected_script = res.injected_script;
        self.cache_put(cache_key(page_url), Arc::new(CosmeticMeta { generichide, exceptions: res.exceptions }));
        CosmeticStart { generichide, injected_script, css }
    }

    /// The scriptlets (`##+js(...)`) for a page (or frame) URL as one JavaScript source ("" when none).
    /// Not wrapped: the caller runs it inside a function so its helper functions stay out of the page.
    pub fn injected_script(&self, page_url: &str) -> String {
        self.engine.url_cosmetic_resources(page_url).injected_script
    }

    /// Hostname-specific cosmetic CSS: one `display:none` rule per selector so a single invalid
    /// selector cannot invalidate the others, followed by the `:style()` rules that are plain CSS.
    pub fn cosmetic_css(&self, page_url: &str) -> String {
        self.cosmetic_start(page_url).css
    }

    /// Generic (class/id based) cosmetic CSS for the classes and ids found on a page.
    /// Uses cached `(generichide, exceptions)` when available to avoid re-running
    /// `url_cosmetic_resources` and contending on the blocker's regex mutex.
    pub fn generic_css(&self, page_url: &str, classes: &[&str], ids: &[&str]) -> String {
        let key = cache_key(page_url);
        let meta = match self.cache_get(key) {
            Some(m) => m,
            None => {
                let res = self.engine.url_cosmetic_resources(page_url);
                let m = Arc::new(CosmeticMeta { generichide: res.generichide, exceptions: res.exceptions });
                self.cache_put(key, Arc::clone(&m));
                m
            }
        };
        if meta.generichide {
            return String::new();
        }
        let selectors = self.engine.hidden_class_id_selectors(classes, ids, &meta.exceptions);
        selectors_to_css(selectors.iter().map(String::as_str))
    }
}

fn selectors_to_css<'a>(selectors: impl Iterator<Item = &'a str>) -> String {
    let (lower, _) = selectors.size_hint();
    let mut css = String::with_capacity(lower.saturating_mul(40));
    for s in selectors {
        if !safe_selector(s) {
            continue;
        }
        css.push_str(s);
        css.push_str("{display:none!important}\n");
    }
    css
}

/// `{`/`}` would break out of the rule; newlines/`<` have no business in a selector; a leading `@`
/// would turn the "selector" into an at-rule (`@import url(...)` loads a stylesheet).
fn safe_selector(s: &str) -> bool {
    !s.is_empty() && !s.contains(['{', '}', '\n', '\r', '<']) && !s.trim_start().starts_with('@')
}

/// uBO/ABP procedural pseudo-classes: not CSS, the browser would drop the whole rule.
fn is_procedural(selector: &str) -> bool {
    const OPS: [&str; 12] = [
        ":has-text(", ":upward(", ":xpath(", ":matches-css(", ":matches-css-before(", ":matches-css-after(",
        ":min-text-length(", ":watch-attr(", ":matches-path(", ":matches-attr(", ":others(", ":-abp-",
    ];
    OPS.iter().any(|op| selector.contains(op))
}

/// Turns JSON-encoded `ProceduralOrActionFilter`s into CSS rules. Only `selector:style(...)` with a
/// single plain CSS selector is supported; procedural operators (`:has-text`, ...) and the
/// remove/remove-class/remove-attr actions need in-page JS and are skipped. Like uBO, every
/// declaration gets `!important`.
fn style_actions_to_css<'a>(filters: impl Iterator<Item = &'a str>) -> String {
    let mut css = String::new();
    for json in filters {
        if !json.contains("\"style\"") {
            continue;
        }
        let Ok(filter) = serde_json::from_str::<ProceduralOrActionFilter>(json) else { continue };
        if !matches!(filter.action, Some(CosmeticFilterAction::Style(_))) {
            continue;
        }
        let Some((selector, style)) = filter.as_css() else { continue };
        if !safe_selector(&selector) || is_procedural(&selector) {
            continue;
        }
        let Some(style) = important_declarations(&style) else { continue };
        css.push_str(&selector);
        css.push('{');
        css.push_str(&style);
        css.push_str("}\n");
    }
    css
}

/// Normalizes a `:style()` argument to `a:b!important;c:d!important`. `None` for anything that
/// could escape the rule or load resources.
fn important_declarations(style: &str) -> Option<String> {
    let lower = style.to_ascii_lowercase();
    if style.contains(['{', '}', '\n', '\r', '<', '\\', '@', '"', '\'']) || lower.contains("url(") || lower.contains("/*") || lower.contains("expression(") {
        return None;
    }
    let mut out = Vec::new();
    let mut depth = 0i32;
    let mut start = 0;
    let mut parts = Vec::new();
    for (i, c) in style.char_indices() {
        match c {
            '(' => depth += 1,
            ')' => depth -= 1,
            ';' if depth == 0 => {
                parts.push(&style[start..i]);
                start = i + 1;
            }
            _ => {}
        }
    }
    parts.push(&style[start..]);
    if depth != 0 {
        return None;
    }
    for decl in parts.into_iter().map(str::trim).filter(|d| !d.is_empty()) {
        let (name, value) = decl.split_once(':')?;
        let (name, value) = (name.trim(), value.trim());
        if name.is_empty() || value.is_empty() {
            return None;
        }
        let value = value.trim_end_matches(|c: char| c == ' ').to_string();
        let has_important = value.to_ascii_lowercase().replace(' ', "").ends_with("!important");
        out.push(if has_important { format!("{name}:{value}") } else { format!("{name}:{value}!important") });
    }
    if out.is_empty() { None } else { Some(out.join(";")) }
}

/// Read-only private `mmap` guard so `MonoEngine::load` deserializes straight from page cache without
/// allocating a multi-megabyte `Vec<u8>` copy on the native heap during app start.
#[cfg(any(target_os = "linux", target_os = "android"))]
struct ReadOnlyMap {
    ptr: *mut std::ffi::c_void,
    len: usize,
}

#[cfg(any(target_os = "linux", target_os = "android"))]
impl ReadOnlyMap {
    fn open(path: &Path) -> std::io::Result<Option<Self>> {
        use std::ffi::{c_int, c_long, c_void};
        use std::os::unix::io::AsRawFd;

        const PROT_READ: c_int = 1;
        const MAP_PRIVATE: c_int = 2;
        const MAP_FAILED: *mut c_void = !0usize as *mut c_void;

        unsafe extern "C" {
            fn mmap(addr: *mut c_void, length: usize, prot: c_int, flags: c_int, fd: c_int, offset: c_long) -> *mut c_void;
        }

        let file = fs::File::open(path)?;
        let len_u64 = file.metadata()?.len();
        if len_u64 == 0 {
            return Ok(None);
        }
        let Ok(len) = usize::try_from(len_u64) else {
            return Ok(None);
        };
        // SAFETY: `file` is a valid open fd, `len > 0`, `offset == 0`, read-only private mapping.
        // `MonoEngine::save` writes atomically via temp file + rename, never mutating the mapped inode.
        let ptr = unsafe { mmap(std::ptr::null_mut(), len, PROT_READ, MAP_PRIVATE, file.as_raw_fd(), 0) };
        if ptr == MAP_FAILED {
            return Ok(None);
        }
        Ok(Some(Self { ptr, len }))
    }

    fn as_slice(&self) -> &[u8] {
        // SAFETY: `ptr` is valid for `len` bytes until `Drop` unmaps it.
        unsafe { std::slice::from_raw_parts(self.ptr as *const u8, self.len) }
    }
}

#[cfg(any(target_os = "linux", target_os = "android"))]
impl Drop for ReadOnlyMap {
    fn drop(&mut self) {
        use std::ffi::{c_int, c_void};
        unsafe extern "C" {
            fn munmap(addr: *mut c_void, length: usize) -> c_int;
        }
        // SAFETY: `ptr` and `len` came from a successful `mmap` in `ReadOnlyMap::open`.
        unsafe {
            munmap(self.ptr, self.len);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const RULES: &str = "\
||ads.example.com^
||tracker.example.net^$third-party
@@||ads.example.com/allowed.js^
||important.example.org^$important
@@||important.example.org^
||img.example.org^$image
example.com##.ad-banner
##.sponsored
";

    fn engine() -> MonoEngine {
        MonoEngine::from_list_texts([RULES.to_string()])
    }

    #[test]
    fn blocks_domain_rule() {
        let e = engine();
        assert!(e.check("https://ads.example.com/x.js", "https://page.org/", "script"));
        assert!(!e.check("https://good.example.com/x.js", "https://page.org/", "script"));
    }

    #[test]
    fn exception_rule_wins() {
        let e = engine();
        assert!(!e.check("https://ads.example.com/allowed.js", "https://page.org/", "script"));
    }

    #[test]
    fn important_beats_exception() {
        let e = engine();
        assert!(e.check("https://important.example.org/a", "https://page.org/", "script"));
    }

    #[test]
    fn third_party_option() {
        let e = engine();
        let u = "https://tracker.example.net/p.gif";
        assert!(e.check(u, "https://page.org/", "image"));
        // first party: same registrable domain
        assert!(!e.check(u, "https://www.example.net/", "image"));
    }

    #[test]
    fn type_option() {
        let e = engine();
        assert!(e.check("https://img.example.org/a.png", "https://page.org/", "image"));
        assert!(!e.check("https://img.example.org/a.js", "https://page.org/", "script"));
    }

    #[test]
    fn invalid_url_is_not_blocked() {
        assert!(!engine().check("not a url", "https://page.org/", "script"));
    }

    #[test]
    fn cosmetic_hostname_rules() {
        let e = engine();
        let css = e.cosmetic_css("https://example.com/page");
        assert!(css.contains(".ad-banner{display:none!important}"), "{css}");
        assert!(!e.cosmetic_css("https://other.org/").contains(".ad-banner"));
    }

    #[test]
    fn generic_class_selectors() {
        let e = engine();
        let css = e.generic_css("https://other.org/", &["sponsored", "x"], &[]);
        assert!(css.contains(".sponsored{display:none!important}"), "{css}");
        assert!(e.generic_css("https://other.org/", &["x"], &[]).is_empty());
    }

    #[test]
    fn cosmetic_start_combines_script_css_generichide_and_populates_cache() {
        let rules = "\
example.com##.ad-box
example.com##+js(set-constant, x, true)
##.generic-ad
@@||clean.example.com^$generichide
clean.example.com##.site-specific
";
        let e = MonoEngine::from_list_texts([rules.to_string()]);
        let start = e.cosmetic_start("https://example.com/page#frag");
        assert!(!start.generichide);
        assert!(start.injected_script.contains("setConstant(\"x\", \"true\")"));
        assert!(start.css.contains(".ad-box{display:none!important}"));
        let encoded = start.encode();
        assert!(encoded.starts_with("0:"));
        // Cache populated by cosmetic_start is reused by generic_css (ignoring fragment).
        let generic = e.generic_css("https://example.com/page#other", &["generic-ad"], &[]);
        assert!(generic.contains(".generic-ad{display:none!important}"), "{generic}");

        let gh = e.cosmetic_start("https://clean.example.com/");
        assert!(gh.generichide);
        assert!(gh.css.contains(".site-specific{display:none!important}"));
        assert!(gh.encode().starts_with("1:"));
        assert!(e.generic_css("https://clean.example.com/", &["generic-ad"], &[]).is_empty());
    }

    #[test]
    fn cosmetic_start_encode_uses_utf16_script_length() {
        let start = CosmeticStart {
            generichide: false,
            injected_script: "/* — 😀 */".to_string(), // 1+1+1+1+1+2+1+1+1 = 10 UTF-16 units (not 13 UTF-8 bytes)
            css: ".a{display:none!important}\n".to_string(),
        };
        let encoded = start.encode();
        assert!(encoded.starts_with("0:10:/* — 😀 */.a{"), "{encoded}");
    }

    #[test]
    fn selector_sanitizing() {
        let css = selectors_to_css(["a{b}", ".ok", ""].into_iter());
        assert_eq!(css, ".ok{display:none!important}\n");
    }

    fn css_for(rules: &str, url: &str) -> String {
        MonoEngine::from_list_texts([rules.to_string()]).cosmetic_css(url)
    }

    #[test]
    fn style_rule_becomes_css() {
        let css = css_for("example.com##.x:style(color: red; margin:0 !important)", "https://example.com/");
        assert!(css.contains(".x{color:red!important;margin:0 !important}\n"), "{css}");
        assert!(!css_for("example.com##.x:style(color: red)", "https://other.org/").contains(".x{"));
    }

    #[test]
    fn procedural_and_remove_rules_are_skipped() {
        let rules = "example.com##.a:has-text(promo):style(color:red)\nexample.com##.b:remove()\nexample.com##.c:remove-attr(onclick)\nexample.com##.d:upward(2):style(color:red)\nexample.com##.e:style(color:red)";
        let css = css_for(rules, "https://example.com/");
        assert!(css.contains(".e{color:red!important}"), "{css}");
        for bad in [".a", ".b", ".c", ".d"] {
            assert!(!css.contains(&format!("{bad}{{")), "{bad} leaked: {css}");
            assert!(!css.contains(&format!("{bad}:")), "{bad} leaked: {css}");
        }
    }

    #[test]
    fn at_rule_selectors_are_rejected() {
        let css = css_for("example.com##@import url(https://evil.example/x.css); zz\nexample.com##@import url(https://evil.example/y.css); a:style(color:red)\nexample.com##.ok", "https://example.com/");
        assert!(!css.contains("@import"), "{css}");
        assert!(css.contains(".ok{display:none!important}"), "{css}");
    }

    #[test]
    fn malicious_style_is_rejected() {
        for style in ["x:y}body{display:none", "background:url(https://evil/x.png)", "a:b;}", "a:b\\9", "a:'b'", "a", "a:b<c"] {
            assert_eq!(important_declarations(style), None, "{style}");
        }
        assert_eq!(important_declarations("a:calc(1px + 2px); b:c").as_deref(), Some("a:calc(1px + 2px)!important;b:c!important"));
        let json = r#"{"selector":[{"type":"css-selector","arg":"a{b}"}],"action":{"type":"style","arg":"color:red"}}"#;
        assert_eq!(style_actions_to_css([json].into_iter()), "");
        let json = r#"{"selector":[{"type":"css-selector","arg":".a"}],"action":{"type":"style","arg":"color:red;}x{y:z"}}"#;
        assert_eq!(style_actions_to_css([json].into_iter()), "");
        assert_eq!(style_actions_to_css(["not json"].into_iter()), "");
    }

    #[test]
    fn builtin_reddit_rule() {
        let e = MonoEngine::from_list_texts(Vec::<String>::new());
        let css = e.cosmetic_css("https://www.reddit.com/r/x/");
        assert_eq!(css, "body.rpl-scroll-lock:has(#data-protection-consent-sheet[open]){overflow:visible !important}\n");
        assert!(!e.cosmetic_css("https://example.com/").contains("rpl-scroll-lock"));
    }

    #[test]
    fn has_selector_in_style_rule() {
        let rules = "reddit.com##body.rpl-scroll-lock:has(#data-protection-consent-sheet[open]):style(overflow: visible !important)";
        let json = MonoEngine::from_list_texts([rules.to_string()])
            .engine
            .url_cosmetic_resources("https://www.reddit.com/")
            .procedural_actions;
        eprintln!("has-in-style procedural_actions: {json:?}");
        let css = css_for(rules, "https://www.reddit.com/");
        eprintln!("has-in-style css: {css:?}");
        assert!(css.contains(":has(#data-protection-consent-sheet[open])"), "{css}");
    }

    fn script_for(rules: &str, url: &str) -> String {
        MonoEngine::from_list_texts([rules.to_string()]).injected_script(url)
    }

    #[test]
    fn scriptlet_is_injected_only_on_its_site() {
        let rules = "example.com##+js(abort-on-property-read, adsbygoogle)\nexample.com##+js(set-constant, site.flag, true)\n##+js(set-constant, generic.flag, true)";
        let script = script_for(rules, "https://www.example.com/page");
        assert!(script.contains("abortOnPropertyRead(\"adsbygoogle\")"), "{script}");
        assert!(script.contains("setConstant(\"site.flag\", \"true\")"), "{script}");
        // Helpers and the scriptlet bodies come with it, before the invocations.
        assert!(script.contains("function monoOnChain("), "{script}");
        assert!(script.find("function abortOnPropertyRead").unwrap() < script.find("try {\nabortOnPropertyRead").unwrap());
        let other = script_for(rules, "https://other.org/");
        assert!(!other.contains("abortOnPropertyRead(\"adsbygoogle\")"), "{other}");
        assert!(other.is_empty(), "{other}");
        // A rule without a domain is not injected anywhere (the engine does not support generic scriptlets).
        assert!(!script.contains("generic.flag"), "{script}");
    }

    #[test]
    fn scriptlet_arguments_cannot_break_out_of_their_string() {
        let script = script_for("example.com##+js(abort-on-property-read, \"x\\\"); alert(1); (\")", "https://example.com/");
        // The whole argument stays one JSON string: the quote is escaped, the call is closed by the engine.
        assert!(script.contains("abortOnPropertyRead(\"x\\\\\\\"); alert(1); (\")\n"), "{script}");
    }

    #[test]
    fn scriptlet_exceptions_and_unknown_names() {
        let rules = "example.com##+js(abort-on-property-read, a)\nexample.com#@#+js(abort-on-property-read, a)\nexample.com##+js(no-such-scriptlet, b)";
        let script = script_for(rules, "https://example.com/");
        assert!(!script.contains("no-such-scriptlet") && !script.contains("(\"b\")"), "{script}");
        assert!(!script.contains("abortOnPropertyRead(\"a\")"), "{script}");
    }

    #[test]
    fn every_scriptlet_alias_resolves() {
        for (alias, call) in [
            ("aopr", "abortOnPropertyRead"),
            ("aopw", "abortOnPropertyWrite"),
            ("abort-current-script", "abortCurrentScript"),
            ("acs", "abortCurrentScript"),
            ("acis", "abortCurrentScript"),
            ("set", "setConstant"),
            ("nostif", "noSetTimeoutIf"),
            ("no-setTimeout-if", "noSetTimeoutIf"),
            ("nosiif", "noSetIntervalIf"),
            ("norafif", "noRequestAnimationFrameIf"),
            ("aeld", "preventAddEventListener"),
            ("ra", "removeAttr"),
            ("rc", "removeClass"),
            ("json-prune", "jsonPrune"),
            ("nowoif", "windowOpenDefuser"),
            ("nofetch", "noFetchIf"),
            ("nowebrtc", "noWebrtc"),
        ] {
            let script = script_for(&format!("example.com##+js({alias}, a, b)"), "https://example.com/");
            assert!(script.contains(&format!("{call}(")) && script.contains(&format!("function {call}(")), "{alias}: {script}");
        }
    }

    #[test]
    fn brave_resources_are_injectable_scripts() {
        let script = script_for("example.com##+js(touch-fix)", "https://example.com/");
        assert!(script.contains("delete Document.prototype.createTouch"), "{script}");
        let script = script_for("example.com##+js(brave-disable-pageview-api)", "https://example.com/");
        assert!(script.contains("visibilitychange"), "{script}");
    }

    #[test]
    fn privileged_scriptlets_are_not_available() {
        // uBlock Origin's `trusted-*` scriptlets (cookies, storage, eval) are neither bundled nor injectable.
        assert!(script_for("example.com##+js(trusted-set-cookie, a, b)", "https://example.com/").is_empty());
    }

    #[test]
    fn redirect_replaces_a_blocked_request() {
        let e = MonoEngine::from_list_texts(["||ads.example.com/ad.js$redirect=noopjs\n||ads.example.com/pixel.gif$redirect=1x1.gif".to_string()]);
        let Verdict::Redirect(js) = e.verdict("https://ads.example.com/ad.js", "https://page.org/", "script") else { panic!("not redirected") };
        assert!(js.starts_with("data:application/javascript;base64,"), "{js}");
        let Verdict::Redirect(gif) = e.verdict("https://ads.example.com/pixel.gif", "https://page.org/", "image") else { panic!("not redirected") };
        assert_eq!(gif, "data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAICRAEAOw==");
        assert!(e.check("https://ads.example.com/ad.js", "https://page.org/", "script"));
        assert_eq!(e.verdict("https://good.example.com/ad.js", "https://page.org/", "script"), Verdict::Allow);
    }

    #[test]
    fn redirect_rule_only_applies_to_blocked_requests() {
        let e = MonoEngine::from_list_texts(["||ads.example.com^\n||ads.example.com^$redirect-rule=noopjs:5\n||clean.example.com/x.js$redirect-rule=noopjs".to_string()]);
        assert!(matches!(e.verdict("https://ads.example.com/a.js", "https://page.org/", "script"), Verdict::Redirect(_)));
        // `redirect-rule` alone blocks nothing.
        assert_eq!(e.verdict("https://clean.example.com/x.js", "https://page.org/", "script"), Verdict::Allow);
    }

    #[test]
    fn redirect_exception_and_unknown_resource() {
        let e = MonoEngine::from_list_texts(["||ads.example.com^$redirect=noopjs\n@@||ads.example.com/ok.js^\n||other.example.com^$redirect=nothing-like-this".to_string()]);
        assert_eq!(e.verdict("https://ads.example.com/ok.js", "https://page.org/", "script"), Verdict::Allow);
        // A resource that does not exist: the request is still blocked.
        assert_eq!(e.verdict("https://other.example.com/a.js", "https://page.org/", "script"), Verdict::Block);
    }

    #[test]
    fn every_redirect_resource_is_served_with_its_type() {
        for (name, mime) in [
            ("noop.js", "application/javascript"), ("noopjs", "application/javascript"), ("noop.css", "text/css"), ("noopcss", "text/css"),
            ("noop.html", "text/html"), ("noopframe", "text/html"), ("noop.txt", "text/plain"), ("nooptext", "text/plain"),
            ("noop.json", "application/json"), ("noopjson", "application/json"), ("empty", "text/plain"),
            ("1x1.gif", "image/gif"), ("1x1-transparent.gif", "image/gif"), ("2x2.png", "image/png"), ("3x2.png", "image/png"),
            ("32x32.png", "image/png"), ("noop-0.1s.mp3", "audio/mp3"), ("noopmp3-0.1s", "audio/mp3"),
            ("noop-1s.mp4", "video/mp4"), ("noopmp4-1s", "video/mp4"),
            ("google-analytics.com/analytics.js", "application/javascript"), ("google-analytics_ga.js", "application/javascript"),
            ("googletagmanager.com/gtm.js", "application/javascript"), ("googletagservices_gpt.js", "application/javascript"),
            ("googlesyndication.com/adsbygoogle.js", "application/javascript"),
        ] {
            let e = MonoEngine::from_list_texts([format!("||r.example.com^$redirect={name}")]);
            match e.verdict("https://r.example.com/x", "https://page.org/", "other") {
                Verdict::Redirect(url) => assert!(url.starts_with(&format!("data:{mime};base64,")), "{name}: {}", &url[..url.len().min(60)]),
                other => panic!("{name}: {other:?}"),
            }
        }
        // A scriptlet / helper is never served as a redirect.
        let e = MonoEngine::from_list_texts(["||r.example.com^$redirect=abort-on-property-read.js".to_string()]);
        assert_eq!(e.verdict("https://r.example.com/x", "https://page.org/", "script"), Verdict::Block);
    }

    #[test]
    fn resources_survive_the_serialized_cache() {
        let dir = std::env::temp_dir().join(format!("monoadblock-res-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("engine.bin");
        MonoEngine::from_list_texts(["||r.example.com^$redirect=noopjs\nexample.com##+js(aopr, x)".to_string()]).save(&path).unwrap();
        let loaded = MonoEngine::load(&path).unwrap();
        assert!(matches!(loaded.verdict("https://r.example.com/a.js", "https://page.org/", "script"), Verdict::Redirect(_)));
        assert!(loaded.injected_script("https://example.com/").contains("abortOnPropertyRead(\"x\")"));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn serialize_roundtrip() {
        let dir = std::env::temp_dir().join(format!("monoadblock-test-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("engine.bin");
        engine().save(&path).unwrap();
        let loaded = MonoEngine::load(&path).unwrap();
        assert!(loaded.check("https://ads.example.com/x.js", "https://page.org/", "script"));
        assert!(!loaded.check("https://ads.example.com/allowed.js", "https://page.org/", "script"));
        fs::write(&path, b"garbage").unwrap();
        assert!(MonoEngine::load(&path).is_err());
        fs::write(&path, b"").unwrap();
        assert!(MonoEngine::load(&path).is_err());
        assert!(MonoEngine::load(&dir.join("missing.bin")).is_err());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn from_files_skips_missing() {
        let dir = std::env::temp_dir().join(format!("monoadblock-files-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let list = dir.join("l.txt");
        fs::write(&list, RULES).unwrap();
        let (e, n) = MonoEngine::from_files(&[list, dir.join("missing.txt")]);
        assert_eq!(n, 1);
        assert!(e.check("https://ads.example.com/x.js", "https://page.org/", "script"));
        let _ = fs::remove_dir_all(&dir);
    }

    /// Manual smoke test against real lists: `MONO_LISTS_DIR=/path cargo test --release -- --ignored --nocapture`
    #[test]
    #[ignore]
    fn real_lists_smoke() {
        let dir = std::env::var("MONO_LISTS_DIR").expect("MONO_LISTS_DIR");
        let mut paths: Vec<_> = fs::read_dir(&dir).unwrap().map(|e| e.unwrap().path()).collect();
        paths.sort();
        let t = std::time::Instant::now();
        let (e, n) = MonoEngine::from_files(&paths);
        eprintln!("built from {n} lists in {:?}", t.elapsed());
        let out = std::env::temp_dir().join("monoadblock-real.bin");
        e.save(&out).unwrap();
        eprintln!("serialized {} bytes", fs::metadata(&out).unwrap().len());
        let t = std::time::Instant::now();
        let e = MonoEngine::load(&out).unwrap();
        eprintln!("loaded in {:?}", t.elapsed());
        for (u, ty) in [
            ("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "script"),
            ("https://www.google-analytics.com/analytics.js", "script"),
            ("https://example.com/style.css", "stylesheet"),
        ] {
            eprintln!("{u} -> {}", e.check(u, "https://news.example.org/", ty));
        }
        let t = std::time::Instant::now();
        for _ in 0..1000 {
            e.check("https://cdn.example.org/assets/app.js", "https://news.example.org/", "script");
        }
        eprintln!("1000 checks: {:?}", t.elapsed());
        eprintln!("cosmetic css bytes (youtube.com): {}", e.cosmetic_css("https://www.youtube.com/").len());
    }
}
