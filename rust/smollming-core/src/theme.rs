//! Theme manifest (`theme.conf`) schema and checks.
//!
//! A theme is a folder `assets/themes/<id>/` with a `theme.conf` of `key=value` lines and the
//! files it points to. The engine never hardcodes a character: another repo can ship a different
//! folder and nothing else changes. The app reads the file with `java.util.Properties`; the schema
//! lives here so CI can check every shipped theme (required keys, colours, files, credits).

use std::collections::HashMap;
use std::fmt;

/// Keys every theme must have.
pub const REQUIRED: &[&str] = &[
    "id",
    "name",
    "character",
    "accent",
    "accent_dark",
    "bg_dark",
    "bg_light",
    "surface_dark",
    "surface_light",
    "on_accent",
    "on_accent_dark",
    "secondary",
    "secondary_dark",
    "text_light",
    "text_dark",
    "muted_light",
    "muted_dark",
    "variant_light",
    "variant_dark",
    "outline_light",
    "outline_dark",
    "wallpaper",
    "card",
    "splash",
    "header",
    "icon",
    "credits",
];

/// Keys whose value is a file inside the theme folder.
pub const FILE_KEYS: &[&str] = &["wallpaper", "card", "splash", "header", "icon", "credits"];

/// Keys whose value is a colour, `#RRGGBB` or `#AARRGGBB`.
pub const COLOR_KEYS: &[&str] = &[
    "accent",
    "accent_dark",
    "bg_dark",
    "bg_light",
    "surface_dark",
    "surface_light",
    "on_accent",
    "on_accent_dark",
    "secondary",
    "secondary_dark",
    "text_light",
    "text_dark",
    "muted_light",
    "muted_dark",
    "variant_light",
    "variant_dark",
    "outline_light",
    "outline_dark",
];

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ThemeError {
    Missing(String),
    BadColor(String, String),
    BadLine(usize),
    BadId(String),
    File(String),
}

impl fmt::Display for ThemeError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Missing(k) => write!(f, "missing key `{k}`"),
            Self::BadColor(k, v) => write!(f, "`{k}` is not a colour: `{v}`"),
            Self::BadLine(n) => write!(f, "line {n} is not `key=value`"),
            Self::BadId(v) => write!(f, "bad theme id `{v}`"),
            Self::File(m) => write!(f, "{m}"),
        }
    }
}

impl std::error::Error for ThemeError {}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ThemeConf {
    map: HashMap<String, String>,
}

/// `#RRGGBB` (opaque) or `#AARRGGBB` to a packed ARGB number.
pub fn parse_color(s: &str) -> Option<u32> {
    let h = s.trim().strip_prefix('#')?;
    if !h.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    match h.len() {
        6 => u32::from_str_radix(h, 16).ok().map(|v| 0xFF00_0000 | v),
        8 => u32::from_str_radix(h, 16).ok(),
        _ => None,
    }
}

impl ThemeConf {
    pub fn parse(text: &str) -> Result<Self, ThemeError> {
        let mut map = HashMap::new();
        for (i, raw) in text.lines().enumerate() {
            let line = raw.trim();
            if line.is_empty() || line.starts_with('#') {
                continue;
            }
            let Some((k, v)) = line.split_once('=') else {
                return Err(ThemeError::BadLine(i + 1));
            };
            map.insert(k.trim().to_string(), v.trim().to_string());
        }
        for k in REQUIRED {
            if map.get(*k).is_none_or(|v| v.is_empty()) {
                return Err(ThemeError::Missing((*k).to_string()));
            }
        }
        for k in COLOR_KEYS {
            let v = &map[*k];
            if parse_color(v).is_none() {
                return Err(ThemeError::BadColor((*k).to_string(), v.clone()));
            }
        }
        let id = &map["id"];
        if !id
            .bytes()
            .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-' || b == b'_')
        {
            return Err(ThemeError::BadId(id.clone()));
        }
        Ok(Self { map })
    }

    pub fn get(&self, key: &str) -> Option<&str> {
        self.map.get(key).map(String::as_str)
    }

    pub fn color(&self, key: &str) -> Option<u32> {
        self.get(key).and_then(parse_color)
    }

    /// Every `voice.<name>` entry as `(name, file)`, sorted by name.
    pub fn voices(&self) -> Vec<(&str, &str)> {
        let mut v: Vec<(&str, &str)> = self
            .map
            .iter()
            .filter_map(|(k, f)| k.strip_prefix("voice.").map(|n| (n, f.as_str())))
            .collect();
        v.sort();
        v
    }

    /// Every `sfx.<action>` entry as `(action, file)`, sorted by action. These are the short sounds the
    /// app plays for its own actions; a theme without one simply stays silent for that action.
    pub fn sfx(&self) -> Vec<(&str, &str)> {
        let mut v: Vec<(&str, &str)> = self
            .map
            .iter()
            .filter_map(|(k, f)| k.strip_prefix("sfx.").map(|n| (n, f.as_str())))
            .collect();
        v.sort();
        v
    }

    /// Files the theme points to, relative to its folder.
    pub fn files(&self) -> Vec<&str> {
        let mut out: Vec<&str> = FILE_KEYS.iter().filter_map(|k| self.get(k)).collect();
        out.extend(self.voices().into_iter().map(|(_, f)| f));
        // an sfx value may be a comma separated list of clips (`sfx.<action>.mix`)
        for (_, list) in self.sfx() {
            out.extend(list.split(',').map(str::trim).filter(|f| !f.is_empty()));
        }
        out
    }
}

/// Checks a theme folder on disk: manifest, every referenced file, and a non-empty credits file.
pub fn validate_dir(dir: &std::path::Path) -> Result<ThemeConf, ThemeError> {
    let conf_path = dir.join("theme.conf");
    let text = std::fs::read_to_string(&conf_path)
        .map_err(|e| ThemeError::File(format!("{}: {e}", conf_path.display())))?;
    let conf = ThemeConf::parse(&text)?;
    for f in conf.files() {
        if f.contains("..") || f.starts_with('/') {
            return Err(ThemeError::File(format!("unsafe path `{f}`")));
        }
        let p = dir.join(f);
        let meta =
            std::fs::metadata(&p).map_err(|e| ThemeError::File(format!("{}: {e}", p.display())))?;
        if meta.len() == 0 {
            return Err(ThemeError::File(format!("{} is empty", p.display())));
        }
    }
    Ok(conf)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    const OK: &str = "\
# comment
id=demo
name=Demo
character=Demo
accent=#A11017
accent_dark=#E04A52
bg_dark=#121014
bg_light=#FAF6F6
surface_dark=#1E1A1F
surface_light=#FFFFFF
on_accent=#FFFFFF
on_accent_dark=#0B0E12
secondary=#2FAE7C
secondary_dark=#3DBE8B
text_light=#14181D
text_dark=#ECEFF3
muted_light=#6A6470
muted_dark=#9A94A3
variant_light=#E6E2E6
variant_dark=#2A2630
outline_light=#1A14181D
outline_dark=#1AFFFFFF
wallpaper=w.webp
card=c.webp
splash=s.webp
header=h.webp
icon=i.webp
credits=CREDITS.txt
voice.hello=voice/a.ogg
sfx.button_tap=voice/b.ogg
sfx.button_tap.mix=voice/b.ogg, voice/a.ogg
";

    #[test]
    fn parses_a_good_manifest() {
        let t = ThemeConf::parse(OK).unwrap();
        assert_eq!(t.get("name"), Some("Demo"));
        assert_eq!(t.color("accent"), Some(0xFFA1_1017));
        assert_eq!(t.voices(), vec![("hello", "voice/a.ogg")]);
        assert_eq!(
            t.sfx(),
            vec![
                ("button_tap", "voice/b.ogg"),
                ("button_tap.mix", "voice/b.ogg, voice/a.ogg")
            ]
        );
        assert!(t.files().contains(&"voice/a.ogg"));
        assert!(
            t.files().contains(&"voice/b.ogg"),
            "sfx files are checked on disk too"
        );
    }

    #[test]
    fn rejects_bad_manifests() {
        assert_eq!(
            ThemeConf::parse(&OK.replace("id=demo\n", "")),
            Err(ThemeError::Missing("id".into()))
        );
        assert!(matches!(
            ThemeConf::parse(&OK.replace("#A11017", "red")),
            Err(ThemeError::BadColor(..))
        ));
        assert!(matches!(
            ThemeConf::parse(&OK.replace("id=demo", "id=Bad Id")),
            Err(ThemeError::BadId(_))
        ));
        assert_eq!(ThemeConf::parse("nonsense"), Err(ThemeError::BadLine(1)));
    }

    #[test]
    fn colour_formats() {
        assert_eq!(parse_color("#102030"), Some(0xFF10_2030));
        assert_eq!(parse_color("#80102030"), Some(0x8010_2030));
        assert_eq!(parse_color("102030"), None);
        assert_eq!(parse_color("#12345"), None);
        assert_eq!(parse_color("#12345G"), None);
    }

    /// Every theme folder shipped in the app must be complete and carry its credits.
    #[test]
    fn shipped_themes_are_valid() {
        let root =
            PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../app/src/main/assets/themes");
        let mut seen = 0;
        for e in std::fs::read_dir(&root).expect("themes folder") {
            let p = e.unwrap().path();
            if !p.is_dir() {
                continue;
            }
            let conf = validate_dir(&p).unwrap_or_else(|e| panic!("{}: {e}", p.display()));
            let folder = p.file_name().unwrap().to_string_lossy().to_string();
            assert_eq!(
                conf.get("id"),
                Some(folder.as_str()),
                "id must match folder"
            );
            let credits = std::fs::read_to_string(p.join(conf.get("credits").unwrap())).unwrap();
            assert!(credits.trim().len() > 20, "credits too short in {folder}");
            seen += 1;
        }
        assert!(seen >= 1, "no theme found");
    }
}
