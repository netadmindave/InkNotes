//! Vault: how notes live as files (Markdown + ink JSON), three-way merge for sync, and the small
//! format helpers the lab-notebook features need (CSV plotting, BibTeX, Crossref, iCalendar).
//!
//! Layout of one note folder (see the app's Vault class for the file handling):
//!   note.md    — readable Markdown: front matter (id, kind, fields, tags, paper details) + all text
//!   ink.json   — the full note (pages, strokes, items); what the app opens
//!   other files — attachments, pictures, PDFs, recordings
//!   .versions/ — edit history (gzipped snapshots of ink.json)

use crate::model::{new_id, Field, Item, Note, Page, PaperMeta, Stroke, MARGIN_L, MARGIN_R};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashMap, HashSet};

/* ------------------------------------------------------------------ time */

/// Days since 1970-01-01 → (year, month, day). Howard Hinnant's civil_from_days.
fn civil(z: i64) -> (i64, u32, u32) {
    let z = z + 719468;
    let era = if z >= 0 { z } else { z - 146096 } / 146097;
    let doe = z - era * 146097;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    (if m <= 2 { y + 1 } else { y }, m, d)
}

/// ms since epoch + local offset (minutes) → (y, mo, d, h, mi, s)
pub fn parts(ms: i64, tz_min: i32) -> (i64, u32, u32, u32, u32, u32) {
    let t = ms.div_euclid(1000) + tz_min as i64 * 60;
    let days = t.div_euclid(86400);
    let sec = t.rem_euclid(86400);
    let (y, mo, d) = civil(days);
    (y, mo, d, (sec / 3600) as u32, ((sec % 3600) / 60) as u32, (sec % 60) as u32)
}

/// "2026-12-21 14:32" in local time
pub fn fmt_local(ms: i64, tz_min: i32) -> String {
    let (y, mo, d, h, mi, _) = parts(ms, tz_min);
    format!("{y:04}-{mo:02}-{d:02} {h:02}:{mi:02}")
}

/// "2026-12-21"
pub fn fmt_day(ms: i64, tz_min: i32) -> String {
    let (y, mo, d, _, _, _) = parts(ms, tz_min);
    format!("{y:04}-{mo:02}-{d:02}")
}

fn fmt_utc_ics(ms: i64) -> String {
    let (y, mo, d, h, mi, s) = parts(ms, 0);
    format!("{y:04}{mo:02}{d:02}T{h:02}{mi:02}{s:02}Z")
}

/* -------------------------------------------------------------- markdown */

fn yaml_str(s: &str) -> String {
    if s.is_empty() {
        return "\"\"".into();
    }
    let plain = s.chars().all(|c| c.is_alphanumeric() || " -_./()+,".contains(c))
        && !s.starts_with(' ') && !s.ends_with(' ') && !s.starts_with('-');
    if plain { s.to_string() } else { serde_json::to_string(s).unwrap_or_default() }
}

fn field_key(k: &str) -> String {
    k.trim().to_lowercase().chars().map(|c| if c.is_alphanumeric() { c } else { '_' }).collect()
}

fn item_order(a: &Item, b: &Item) -> std::cmp::Ordering {
    // reading order: rows (within half a line) top to bottom, then left to right
    let row = |i: &Item| (i.y / 16.0).floor() as i64;
    row(a).cmp(&row(b)).then(a.x.partial_cmp(&b.x).unwrap_or(std::cmp::Ordering::Equal))
}

/// The readable Markdown for a note. `ink_text` (optional) maps page index → words read from the
/// handwriting by the search indexer; it is written as a quoted block so search and AI tools can use it.
pub fn to_markdown(n: &Note, tz_min: i32, ink_text: &HashMap<usize, String>) -> String {
    let mut o = String::from("---\n");
    o += &format!("id: {}\n", n.id);
    o += &format!("title: {}\n", yaml_str(&n.title));
    if !n.kind.is_empty() {
        o += &format!("kind: {}\n", n.kind);
    }
    o += &format!("created: {}\n", fmt_local(n.created, tz_min));
    o += &format!("updated: {}\n", fmt_local(n.updated, tz_min));
    if !n.tags.is_empty() {
        o += &format!("tags: [{}]\n", n.tags.iter().map(|t| yaml_str(t)).collect::<Vec<_>>().join(", "));
    }
    for f in &n.fields {
        if !f.v.is_empty() && f.k.to_lowercase() != "tags" {
            o += &format!("{}: {}\n", field_key(&f.k), yaml_str(&f.v.replace('\n', " / ")));
        }
    }
    if let Some(p) = &n.paper_meta {
        for (k, v) in [("doi", &p.doi), ("paper_title", &p.title), ("year", &p.year), ("journal", &p.journal), ("cite_key", &p.key)] {
            if !v.is_empty() {
                o += &format!("{k}: {}\n", yaml_str(v));
            }
        }
        if !p.authors.is_empty() {
            o += &format!("authors: [{}]\n", p.authors.iter().map(|a| yaml_str(a)).collect::<Vec<_>>().join(", "));
        }
    }
    o += "app: InkNotes\n---\n\n";
    let title = if n.title.is_empty() { "Untitled" } else { &n.title };
    o += &format!("# {}\n\n", title);
    let filled: Vec<&Field> = n.fields.iter().filter(|f| !f.v.is_empty()).collect();
    if !filled.is_empty() {
        for f in filled {
            o += &format!("- **{}:** {}\n", f.k, f.v.replace('\n', "  \n  "));
        }
        o += "\n";
    }
    let multi = n.pages.len() > 1;
    for (pi, pg) in n.pages.iter().enumerate() {
        let mut items: Vec<&Item> = pg.items.iter().collect();
        items.sort_by(|a, b| item_order(a, b));
        let has_ink = !pg.strokes.is_empty();
        if multi && (!items.is_empty() || has_ink || pg.bg.is_some()) {
            o += &format!("## Page {}\n\n", pi + 1);
        }
        if let Some(bg) = &pg.bg {
            o += &format!("*PDF page {} of [{}]({})*\n\n", bg.page + 1, bg.pdf, bg.pdf);
        }
        for it in items {
            match it.kind.as_str() {
                "stamp" => o += &format!("### {}\n\n", it.src.trim()),
                "text" if it.style.as_ref().and_then(|s| s.get("stamp")).is_some() => o += &format!("### {}\n\n", it.src.trim()),
                "math" => o += &format!("$$\n{}\n$$\n\n", crate::asciimath::to_tex(&it.src)),
                "image" => o += &format!("![{}]({})\n\n", it.src, it.file),
                "file" => o += &format!("📎 [{}]({})\n\n", if it.src.is_empty() { &it.file } else { &it.src }, it.file),
                "table" => {
                    for (r, row) in it.cells.iter().enumerate() {
                        o += &format!("| {} |\n", row.iter().map(|c| c.replace('|', "\\|").replace('\n', " ")).collect::<Vec<_>>().join(" | "));
                        if r == 0 {
                            o += &format!("|{}\n", " --- |".repeat(row.len().max(1)));
                        }
                    }
                    o += "\n";
                }
                _ => {
                    let t = it.src.trim_end();
                    if !t.is_empty() {
                        o += &format!("{}\n\n", t);
                    }
                }
            }
        }
        if has_ink {
            match ink_text.get(&pi).or_else(|| n.ink_text.get(&pg.id)).filter(|t| !t.trim().is_empty()) {
                Some(t) => o += &format!("> ✍️ Handwriting (read for search): {}\n\n", t.trim().replace('\n', " ")),
                None => o += "> ✍️ Handwriting on this page\n\n",
            }
        }
    }
    if !n.recordings.is_empty() {
        o += "## Recordings\n\n";
        for r in &n.recordings {
            o += &format!("- [{}]({}) ({}:{:02})\n", r.file, r.file, r.ms / 60000, (r.ms / 1000) % 60);
        }
        o += "\n";
    }
    o
}

/// Split front matter from body. Returns (key → value, body).
pub fn front_matter(md: &str) -> (BTreeMap<String, String>, String) {
    let mut map = BTreeMap::new();
    let t = md.trim_start_matches('\u{feff}');
    if let Some(rest) = t.strip_prefix("---\n").or_else(|| t.strip_prefix("---\r\n")) {
        if let Some(end) = rest.find("\n---") {
            for line in rest[..end].lines() {
                if let Some((k, v)) = line.split_once(':') {
                    let v = v.trim();
                    let v = if v.starts_with('"') { serde_json::from_str::<String>(v).unwrap_or_else(|_| v.trim_matches('"').into()) } else { v.to_string() };
                    map.insert(k.trim().to_string(), v);
                }
            }
            let body = &rest[end + 4..];
            return (map, body.trim_start_matches(['\r', '\n']).to_string());
        }
    }
    (map, t.to_string())
}

fn list_value(v: &str) -> Vec<String> {
    v.trim().trim_start_matches('[').trim_end_matches(']').split(',')
        .map(|s| s.trim().trim_matches('"').to_string()).filter(|s| !s.is_empty()).collect()
}

/// A note made from a Markdown file that has no ink.json yet (e.g. a summary page written by an
/// AI assistant into the folder). Text is laid out as typed text items, $$…$$ blocks as formulas.
pub fn from_markdown(md: &str, now: i64, file_stem: &str) -> Note {
    let (fm, body) = front_matter(md);
    let id = fm.get("id").cloned().filter(|s| !s.is_empty()).unwrap_or_else(|| new_id("n", now));
    let mut n = Note::new(id, now, "lined", "letter");
    n.title = fm.get("title").cloned().unwrap_or_default();
    n.kind = fm.get("kind").cloned().unwrap_or_default();
    if let Some(t) = fm.get("tags") {
        n.tags = list_value(t);
    }
    let mut lines: Vec<&str> = body.lines().collect();
    // a leading "# Title" becomes the title
    while lines.first().map(|l| l.trim().is_empty()).unwrap_or(false) {
        lines.remove(0);
    }
    if let Some(h) = lines.first().and_then(|l| l.strip_prefix("# ")) {
        if n.title.is_empty() {
            n.title = h.trim().to_string();
        }
        lines.remove(0);
    }
    if n.title.is_empty() {
        n.title = file_stem.to_string();
    }
    let (w, h) = (n.pages[0].w, n.pages[0].h);
    let cw = w - MARGIN_L - MARGIN_R;
    let lh = 32.0;
    let mut y = 3.0 * lh;
    let mut page = 0usize;
    let mut blocks: Vec<(String, String)> = vec![];
    let mut buf: Vec<&str> = vec![];
    let mut in_math = false;
    for l in lines {
        if in_math {
            if l.trim() == "$$" {
                blocks.push(("math".into(), buf.join("\n")));
                buf.clear();
                in_math = false;
            } else {
                buf.push(l);
            }
            continue;
        }
        if l.trim() == "$$" {
            if !buf.is_empty() {
                blocks.push(("text".into(), buf.join("\n")));
                buf.clear();
            }
            in_math = true;
            continue;
        }
        if l.trim().is_empty() {
            if !buf.is_empty() {
                blocks.push(("text".into(), buf.join("\n")));
                buf.clear();
            }
        } else {
            buf.push(l);
        }
    }
    if !buf.is_empty() {
        blocks.push((if in_math { "math" } else { "text" }.into(), buf.join("\n")));
    }
    let chars_per_line = (cw / 9.0).max(20.0);
    for (kind, src) in blocks {
        let rows: f32 = if kind == "math" { 2.0 } else {
            src.split('\n').map(|l| ((l.chars().count() as f32) / chars_per_line).ceil().max(1.0)).sum()
        };
        let hh = rows * lh;
        if y + hh > h - 56.0 && y > 4.0 * lh {
            n.pages.push(Page::blank(new_id("p", now), w, h));
            page += 1;
            y = 2.0 * lh;
        }
        let mut it = Item::new(&kind, new_id("i", now), MARGIN_L, y, cw);
        it.src = src;
        n.pages[page].items.push(it);
        y += hh + lh;
    }
    n
}

/* ----------------------------------------------------------------- merge */

fn set3<K: Eq + std::hash::Hash + Clone>(base: &[K], ours: &[K], theirs: &[K]) -> Vec<K> {
    let b: HashSet<&K> = base.iter().collect();
    let o: HashSet<&K> = ours.iter().collect();
    let t: HashSet<&K> = theirs.iter().collect();
    let mut out: Vec<K> = vec![];
    let mut seen: HashSet<&K> = HashSet::new();
    // keep ours' order, then theirs' additions
    for k in ours.iter().chain(theirs.iter()) {
        if seen.contains(k) {
            continue;
        }
        let keep = (o.contains(k) && t.contains(k)) || (o.contains(k) && !b.contains(k)) || (t.contains(k) && !b.contains(k));
        if keep {
            out.push(k.clone());
            seen.insert(k);
        }
    }
    out
}

fn pick<T: PartialEq + Clone>(base: &T, ours: &T, theirs: &T) -> (T, bool) {
    if ours == theirs || theirs == base {
        (ours.clone(), false)
    } else if ours == base {
        (theirs.clone(), false)
    } else {
        (ours.clone(), true)
    }
}

fn stroke_key(s: &Stroke) -> String {
    serde_json::to_string(s).unwrap_or_default()
}

fn merge_page(base: Option<&Page>, ours: &Page, theirs: &Page, conflicts: &mut usize) -> Page {
    let empty = Page::blank(ours.id.clone(), ours.w, ours.h);
    let b = base.unwrap_or(&empty);
    let mut p = ours.clone();
    p.w = pick(&b.w, &ours.w, &theirs.w).0;
    p.h = pick(&b.h, &ours.h, &theirs.h).0;
    p.bg = pick(&b.bg, &ours.bg, &theirs.bg).0;
    p.paper = pick(&b.paper, &ours.paper, &theirs.paper).0;
    // strokes: a set — additions and erasures from both sides survive
    let bk: Vec<String> = b.strokes.iter().map(stroke_key).collect();
    let ok: Vec<String> = ours.strokes.iter().map(stroke_key).collect();
    let tk: Vec<String> = theirs.strokes.iter().map(stroke_key).collect();
    let mut by_key: HashMap<String, Stroke> = HashMap::new();
    for s in ours.strokes.iter().chain(theirs.strokes.iter()) {
        by_key.entry(stroke_key(s)).or_insert_with(|| s.clone());
    }
    p.strokes = set3(&bk, &ok, &tk).into_iter().filter_map(|k| by_key.get(&k).cloned()).collect();
    // items by id; the same item changed on both sides → keep both (theirs placed just below)
    let bi: HashMap<&str, &Item> = b.items.iter().map(|i| (i.id.as_str(), i)).collect();
    let oi: HashMap<&str, &Item> = ours.items.iter().map(|i| (i.id.as_str(), i)).collect();
    let ti: HashMap<&str, &Item> = theirs.items.iter().map(|i| (i.id.as_str(), i)).collect();
    let ids = set3(
        &b.items.iter().map(|i| i.id.clone()).collect::<Vec<_>>(),
        &ours.items.iter().map(|i| i.id.clone()).collect::<Vec<_>>(),
        &theirs.items.iter().map(|i| i.id.clone()).collect::<Vec<_>>(),
    );
    let mut items = vec![];
    for id in ids {
        let (o, t, bb) = (oi.get(id.as_str()), ti.get(id.as_str()), bi.get(id.as_str()));
        match (o, t) {
            (Some(o), Some(t)) => {
                let bv = bb.map(|x| (*x).clone());
                if o == t || bv.as_ref() == Some(*t) {
                    items.push((*o).clone());
                } else if bv.as_ref() == Some(*o) {
                    items.push((*t).clone());
                } else {
                    *conflicts += 1;
                    items.push((*o).clone());
                    let mut c = (*t).clone();
                    c.id = format!("{}-c{}", t.id, *conflicts);
                    c.y = o.y + 40.0;
                    if c.kind == "text" {
                        c.src = format!("⟷ Other device's version:\n{}", c.src);
                    }
                    items.push(c);
                }
            }
            (Some(o), None) => {
                // deleted on their side: keep only if we changed it
                if bb.map(|x| *x != *o).unwrap_or(true) { items.push((*o).clone()); }
            }
            (None, Some(t)) => {
                if bb.map(|x| *x != *t).unwrap_or(true) { items.push((*t).clone()); }
            }
            _ => {}
        }
    }
    p.items = items;
    p
}

/// Three-way merge of a note edited on two devices since the last sync (`base`).
/// Returns the merged note and how many things changed on both sides and were kept twice.
pub fn merge3(base: &Note, ours: &Note, theirs: &Note) -> (Note, usize) {
    let mut c = 0usize;
    let mut n = ours.clone();
    let mut chk = |(v, conflict): (String, bool)| { if conflict { c += 1; } v };
    n.title = chk(pick(&base.title, &ours.title, &theirs.title));
    n.kind = chk(pick(&base.kind, &ours.kind, &theirs.kind));
    n.paper = pick(&base.paper, &ours.paper, &theirs.paper).0;
    n.size = pick(&base.size, &ours.size, &theirs.size).0;
    n.pinned = pick(&base.pinned, &ours.pinned, &theirs.pinned).0;
    n.updated = ours.updated.max(theirs.updated);
    n.ink_text = theirs.ink_text.clone();
    n.ink_text.extend(ours.ink_text.clone());
    n.ink_seen = theirs.ink_seen.clone();
    n.ink_seen.extend(ours.ink_seen.clone());
    n.tags = set3(&base.tags, &ours.tags, &theirs.tags);
    let (pm, pc) = pick(&base.paper_meta, &ours.paper_meta, &theirs.paper_meta);
    n.paper_meta = pm;
    if pc { c += 1; }
    // fields by key, keeping ours' order
    let fb: HashMap<&str, &Field> = base.fields.iter().map(|f| (f.k.as_str(), f)).collect();
    let fo: HashMap<&str, &Field> = ours.fields.iter().map(|f| (f.k.as_str(), f)).collect();
    let ft: HashMap<&str, &Field> = theirs.fields.iter().map(|f| (f.k.as_str(), f)).collect();
    let keys = set3(
        &base.fields.iter().map(|f| f.k.clone()).collect::<Vec<_>>(),
        &ours.fields.iter().map(|f| f.k.clone()).collect::<Vec<_>>(),
        &theirs.fields.iter().map(|f| f.k.clone()).collect::<Vec<_>>(),
    );
    n.fields = keys.into_iter().map(|k| {
        let e = Field { k: k.clone(), ..Default::default() };
        let b = fb.get(k.as_str()).copied().unwrap_or(&e);
        let o = fo.get(k.as_str()).copied().unwrap_or(b);
        let t = ft.get(k.as_str()).copied().unwrap_or(b);
        let (mut f, conflict) = pick(b, o, t);
        if conflict {
            c += 1;
            f.v = format!("{} ⟷ {}", o.v, t.v);
        }
        f
    }).collect();
    let rk = |v: &Vec<crate::model::Recording>| v.iter().map(|r| r.file.clone()).collect::<Vec<_>>();
    let rfiles = set3(&rk(&base.recordings), &rk(&ours.recordings), &rk(&theirs.recordings));
    n.recordings = rfiles.iter().filter_map(|f| ours.recordings.iter().chain(theirs.recordings.iter()).find(|r| &r.file == f).cloned()).collect();
    // pages by id
    let pb: HashMap<&str, &Page> = base.pages.iter().map(|p| (p.id.as_str(), p)).collect();
    let po: HashMap<&str, &Page> = ours.pages.iter().map(|p| (p.id.as_str(), p)).collect();
    let pt: HashMap<&str, &Page> = theirs.pages.iter().map(|p| (p.id.as_str(), p)).collect();
    let mut order: Vec<String> = ours.pages.iter().map(|p| p.id.clone()).collect();
    // insert pages new on their side after their predecessor
    for (i, p) in theirs.pages.iter().enumerate() {
        if !po.contains_key(p.id.as_str()) && !pb.contains_key(p.id.as_str()) {
            let at = if i == 0 { 0 } else {
                order.iter().position(|x| *x == theirs.pages[i - 1].id).map(|x| x + 1).unwrap_or(order.len())
            };
            order.insert(at, p.id.clone());
        }
    }
    let mut pages = vec![];
    for id in order {
        let (o, t, b) = (po.get(id.as_str()), pt.get(id.as_str()), pb.get(id.as_str()).copied());
        match (o, t) {
            (Some(o), Some(t)) => pages.push(merge_page(b, o, t, &mut c)),
            (Some(o), None) => if b.map(|b| b != *o).unwrap_or(true) { pages.push((*o).clone()) },
            (None, Some(t)) => if b.map(|b| b != *t).unwrap_or(true) { pages.push((*t).clone()) },
            _ => {}
        }
    }
    if pages.is_empty() {
        pages = ours.pages.clone();
    }
    n.pages = pages;
    (n, c)
}

/* -------------------------------------------------------------- search */

/// All searchable text of a note (title, fields, typed/converted text, paper details).
pub fn search_text(n: &Note) -> String {
    let mut s = vec![n.title.clone()];
    s.extend(n.tags.iter().cloned());
    for f in &n.fields {
        s.push(format!("{} {}", f.k, f.v));
    }
    if let Some(p) = &n.paper_meta {
        s.extend([p.title.clone(), p.authors.join(" "), p.journal.clone(), p.year.clone(), p.doi.clone()]);
    }
    s.extend(n.ink_text.values().cloned());
    for pg in &n.pages {
        for it in &pg.items {
            if !it.src.is_empty() { s.push(it.src.clone()); }
            for r in &it.cells { s.push(r.join(" ")); }
        }
    }
    s.join("\n")
}

/// Every query word (case-insensitive) must appear; returns a short snippet around the first hit.
pub fn search_match(text: &str, query: &str) -> Option<String> {
    let lower = text.to_lowercase();
    let words: Vec<String> = query.to_lowercase().split_whitespace().map(String::from).collect();
    if words.is_empty() {
        return None;
    }
    let mut first = usize::MAX;
    for w in &words {
        let i = lower.find(w.as_str())?;
        first = first.min(i);
    }
    let chars: Vec<(usize, char)> = text.char_indices().collect();
    let ci = chars.iter().position(|(b, _)| *b >= first).unwrap_or(0);
    let a = ci.saturating_sub(40);
    let b = (ci + 80).min(chars.len());
    let snip: String = chars[a..b].iter().map(|(_, c)| if *c == '\n' { ' ' } else { *c }).collect();
    Some(format!("{}{}{}", if a > 0 { "…" } else { "" }, snip.trim(), if b < chars.len() { "…" } else { "" }))
}

/* ----------------------------------------------------------------- CSV */

fn split_csv_line(line: &str, d: char) -> Vec<String> {
    let mut out = vec![];
    let mut cur = String::new();
    let mut q = false;
    let mut it = line.chars().peekable();
    while let Some(c) = it.next() {
        if q {
            if c == '"' {
                if it.peek() == Some(&'"') { cur.push('"'); it.next(); } else { q = false; }
            } else { cur.push(c); }
        } else if c == '"' {
            q = true;
        } else if c == d {
            out.push(cur.trim().to_string());
            cur.clear();
        } else {
            cur.push(c);
        }
    }
    out.push(cur.trim().to_string());
    out
}

fn num(s: &str) -> Option<f64> {
    let t = s.trim();
    if t.is_empty() { return None; }
    t.parse::<f64>().ok().or_else(|| t.replace(',', ".").parse::<f64>().ok()).filter(|v| v.is_finite())
}

/// Parsed table: header names and columns (None where a cell isn't a number), plus text cells for preview.
pub struct Csv {
    pub headers: Vec<String>,
    pub cols: Vec<Vec<Option<f64>>>,
    pub rows: Vec<Vec<String>>,
}

pub fn csv_parse(text: &str) -> Csv {
    let lines: Vec<&str> = text.lines().filter(|l| !l.trim().is_empty() && !l.trim_start().starts_with('#')).collect();
    let sample = lines.iter().take(20).copied().collect::<Vec<_>>().join("\n");
    let d = [',', '\t', ';', ' '].into_iter()
        .max_by_key(|c| { let n = lines.first().map(|l| l.matches(*c).count()).unwrap_or(0); if n == 0 { 0 } else { n * 10 + sample.matches(*c).count() } })
        .unwrap_or(',');
    let split = |l: &str| -> Vec<String> {
        if d == ' ' { l.split_whitespace().map(String::from).collect() } else { split_csv_line(l, d) }
    };
    let rows: Vec<Vec<String>> = lines.iter().map(|l| split(l)).collect();
    let ncol = rows.iter().take(50).map(|r| r.len()).max().unwrap_or(0);
    let header = rows.first().map(|r| r.iter().any(|c| num(c).is_none() && !c.is_empty())).unwrap_or(false);
    let headers: Vec<String> = (0..ncol).map(|i| if header { rows[0].get(i).cloned().filter(|s| !s.is_empty()).unwrap_or(format!("Column {}", i + 1)) } else { format!("Column {}", i + 1) }).collect();
    let body = if header { &rows[1..] } else { &rows[..] };
    let cols = (0..ncol).map(|i| body.iter().map(|r| r.get(i).and_then(|c| num(c))).collect()).collect();
    Csv { headers, cols, rows: rows.into_iter().take(200).collect() }
}

/// Plot-ready data: x column (or row number when x < 0) and y columns, reduced to at most `max_pts`
/// points per series by keeping each bucket's min and max, so spikes stay visible.
pub fn csv_plot(text: &str, x: i64, ys: &[usize], max_pts: usize) -> Value {
    let c = csv_parse(text);
    let n = c.cols.first().map(|v| v.len()).unwrap_or(0);
    let xs: Vec<Option<f64>> = if x >= 0 && (x as usize) < c.cols.len() { c.cols[x as usize].clone() } else { (0..n).map(|i| Some(i as f64)).collect() };
    let numeric: Vec<usize> = (0..c.cols.len()).filter(|&i| {
        let v = &c.cols[i];
        let k = v.iter().filter(|x| x.is_some()).count();
        k > 0 && k * 2 >= v.len()
    }).collect();
    let ys: Vec<usize> = if ys.is_empty() {
        numeric.iter().copied().filter(|&i| i as i64 != x).take(4).collect()
    } else { ys.to_vec() };
    let mut series = vec![];
    for &yi in &ys {
        let Some(col) = c.cols.get(yi) else { continue };
        let pts: Vec<(f64, f64)> = xs.iter().zip(col.iter()).filter_map(|(a, b)| Some(((*a)?, (*b)?))).collect();
        let pts = if pts.len() > max_pts.max(4) {
            let buckets = max_pts / 2;
            let size = pts.len() as f64 / buckets as f64;
            let mut out = vec![];
            for bi in 0..buckets {
                let s = (bi as f64 * size) as usize;
                let e = (((bi + 1) as f64 * size) as usize).min(pts.len());
                if s >= e { continue; }
                let seg = &pts[s..e];
                let lo = seg.iter().enumerate().min_by(|a, b| a.1 .1.partial_cmp(&b.1 .1).unwrap()).unwrap().0;
                let hi = seg.iter().enumerate().max_by(|a, b| a.1 .1.partial_cmp(&b.1 .1).unwrap()).unwrap().0;
                for k in if lo <= hi { [lo, hi] } else { [hi, lo] } { out.push(seg[k]); }
            }
            out
        } else { pts };
        series.push(json!({ "name": c.headers.get(yi).cloned().unwrap_or_default(), "col": yi,
            "pts": pts.iter().flat_map(|(a, b)| [*a, *b]).collect::<Vec<_>>() }));
    }
    json!({ "headers": c.headers, "numeric": numeric, "x": x, "xName": if x >= 0 { c.headers.get(x as usize).cloned().unwrap_or_default() } else { "Row".into() },
        "rows": n, "series": series, "preview": c.rows.iter().take(30).collect::<Vec<_>>() })
}

/* --------------------------------------------------------------- papers */

/// First DOI found in a text (PDF bytes read as Latin-1 work too: many PDFs carry it in metadata).
pub fn find_doi(text: &str) -> Option<String> {
    let re = regex::Regex::new(r"(?i)\b(10\.\d{4,9}/[^\s\x22<>()\[\]{}]+)").ok()?;
    let m = re.captures(text)?.get(1)?.as_str();
    let d = m.trim_end_matches(['.', ',', ';', ':', '\'', '/']);
    Some(d.to_string())
}

fn ascii_fold(s: &str) -> String {
    s.chars().filter_map(|c| {
        let base = match c {
            'á' | 'à' | 'â' | 'ä' | 'ã' | 'å' => 'a', 'é' | 'è' | 'ê' | 'ë' => 'e', 'í' | 'ì' | 'î' | 'ï' => 'i',
            'ó' | 'ò' | 'ô' | 'ö' | 'õ' | 'ø' => 'o', 'ú' | 'ù' | 'û' | 'ü' => 'u', 'ñ' => 'n', 'ç' => 'c', 'ß' => 's',
            c => c,
        };
        if base.is_ascii_alphanumeric() { Some(base.to_ascii_lowercase()) } else { None }
    }).collect()
}

/// Citation key like "smith2024frequency".
pub fn cite_key(m: &PaperMeta) -> String {
    let last = m.authors.first().map(|a| {
        let a = a.trim();
        if let Some((l, _)) = a.split_once(',') { l.to_string() } else { a.split_whitespace().last().unwrap_or("").to_string() }
    }).unwrap_or_default();
    const SKIP: [&str; 8] = ["a", "an", "the", "on", "of", "for", "in", "and"];
    let word = m.title.split_whitespace().map(ascii_fold).find(|w| w.len() > 2 && !SKIP.contains(&w.as_str())).unwrap_or_default();
    let k = format!("{}{}{}", ascii_fold(&last), m.year.trim(), word);
    if k.is_empty() { "paper".into() } else { k }
}

/// Paper details from a Crossref /works/{doi} answer.
pub fn crossref_meta(v: &Value) -> PaperMeta {
    let m = v.get("message").unwrap_or(v);
    let first = |k: &str| m.get(k).and_then(|x| x.as_array()).and_then(|a| a.first()).and_then(|x| x.as_str()).unwrap_or("").to_string();
    let authors = m.get("author").and_then(|a| a.as_array()).map(|a| a.iter().map(|p| {
        let g = p.get("given").and_then(|x| x.as_str()).unwrap_or("");
        let f = p.get("family").and_then(|x| x.as_str()).or_else(|| p.get("name").and_then(|x| x.as_str())).unwrap_or("");
        if g.is_empty() { f.to_string() } else { format!("{f}, {g}") }
    }).collect()).unwrap_or_default();
    let year = ["published-print", "published-online", "issued", "created"].iter()
        .find_map(|k| m.get(*k)?.get("date-parts")?.get(0)?.get(0)?.as_i64()).map(|y| y.to_string()).unwrap_or_default();
    let mut p = PaperMeta {
        doi: m.get("DOI").and_then(|x| x.as_str()).unwrap_or("").to_string(),
        title: first("title"),
        authors,
        year,
        journal: first("container-title"),
        volume: m.get("volume").and_then(|x| x.as_str()).unwrap_or("").to_string(),
        pages: m.get("page").and_then(|x| x.as_str()).unwrap_or("").to_string(),
        url: m.get("URL").and_then(|x| x.as_str()).unwrap_or("").to_string(),
        key: String::new(),
        bibtex: String::new(),
    };
    p.key = cite_key(&p);
    p
}

fn bib_escape(s: &str) -> String {
    s.replace('&', "\\&").replace('%', "\\%").replace('#', "\\#").replace('_', "\\_")
}

/// One BibTeX entry. Uses the publisher's entry (from doi.org) when we have it, with our key.
pub fn bibtex(m: &PaperMeta) -> String {
    let key = if m.key.is_empty() { cite_key(m) } else { m.key.clone() };
    if !m.bibtex.trim().is_empty() {
        let b = m.bibtex.trim();
        if let (Some(open), Some(comma)) = (b.find('{'), b.find(',')) {
            if open < comma {
                return format!("{}{}{}\n", &b[..=open], key, &b[comma..]);
            }
        }
        return format!("{b}\n");
    }
    let mut f = vec![];
    if !m.title.is_empty() { f.push(format!("  title = {{{}}}", bib_escape(&m.title))); }
    if !m.authors.is_empty() { f.push(format!("  author = {{{}}}", bib_escape(&m.authors.join(" and ")))); }
    if !m.journal.is_empty() { f.push(format!("  journal = {{{}}}", bib_escape(&m.journal))); }
    if !m.year.is_empty() { f.push(format!("  year = {{{}}}", m.year)); }
    if !m.volume.is_empty() { f.push(format!("  volume = {{{}}}", m.volume)); }
    if !m.pages.is_empty() { f.push(format!("  pages = {{{}}}", m.pages.replace('-', "--"))); }
    if !m.doi.is_empty() { f.push(format!("  doi = {{{}}}", m.doi)); }
    if !m.url.is_empty() { f.push(format!("  url = {{{}}}", m.url)); }
    let kind = if m.journal.is_empty() { "misc" } else { "article" };
    format!("@{kind}{{{key},\n{}\n}}\n", f.join(",\n"))
}

/* ------------------------------------------------------------- calendar */

fn ics_text(s: &str) -> String {
    s.replace('\\', "\\\\").replace(';', "\\;").replace(',', "\\,").replace('\n', "\\n")
}

fn ics_fold(line: &str) -> String {
    let mut out = String::new();
    let mut n = 0;
    for c in line.chars() {
        let l = c.len_utf8();
        if n + l > 73 {
            out += "\r\n ";
            n = 1;
        }
        out.push(c);
        n += l;
    }
    out
}

/// An iCalendar event for a lab session (uploaded to the Nextcloud calendar over CalDAV).
pub fn ics_event(uid: &str, start: i64, end: i64, summary: &str, description: &str, url: &str, now: i64) -> String {
    let mut lines = vec![
        "BEGIN:VCALENDAR".to_string(), "VERSION:2.0".into(), "PRODID:-//InkNotes//Lab journal//EN".into(),
        "BEGIN:VEVENT".into(), format!("UID:{uid}"), format!("DTSTAMP:{}", fmt_utc_ics(now)),
        format!("DTSTART:{}", fmt_utc_ics(start)), format!("DTEND:{}", fmt_utc_ics(end.max(start + 60_000))),
        format!("SUMMARY:{}", ics_text(summary)),
    ];
    if !description.is_empty() { lines.push(format!("DESCRIPTION:{}", ics_text(description))); }
    if !url.is_empty() { lines.push(format!("URL:{url}")); }
    lines.extend(["CATEGORIES:Lab".to_string(), "END:VEVENT".into(), "END:VCALENDAR".into()]);
    lines.iter().map(|l| ics_fold(l)).collect::<Vec<_>>().join("\r\n") + "\r\n"
}

/* -------------------------------------------------------------- templates */

/// Built-in field sets for new pages of each kind.
pub fn default_fields(kind: &str) -> Vec<Field> {
    let f = |k: &str, t: &str| Field { k: k.into(), v: String::new(), t: t.into() };
    match kind {
        "experiment" => vec![
            f("Project", ""), f("Status", "choice:Planned|In progress|Done|Failed|On hold"),
            f("Goal", "multiline"), f("Setup", "multiline"), f("Instruments", ""),
            f("Sample", ""), f("Conditions", "multiline"),
        ],
        "day" => vec![f("Projects", ""), f("Location", "")],
        "homework" => vec![f("Course", ""), f("Assignment", ""), f("Due", "date")],
        "paper" => vec![f("Status", "choice:To read|Reading|Read|Cite"), f("Summary", "multiline"), f("Key results", "multiline"), f("Questions", "multiline")],
        _ => vec![],
    }
}

/// A file-system-safe folder name from a title.
pub fn safe_name(title: &str) -> String {
    let s: String = title.trim().chars().map(|c| if "/\\:*?\"<>|\0".contains(c) || c.is_control() { '-' } else { c }).collect();
    let s = s.trim_matches(['.', ' ']).to_string();
    let s: String = s.chars().take(80).collect();
    if s.is_empty() { "Untitled".into() } else { s }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model::Pt;

    fn note() -> Note {
        let mut n = Note::new("n1".into(), 1_766_300_000_000, "lined", "letter");
        n.title = "Laser warm-up".into();
        n.kind = "experiment".into();
        n.fields = default_fields("experiment");
        n.fields[0].v = "dn/dT".into();
        let mut t = Item::new("text", "i1".into(), 96.0, 100.0, 600.0);
        t.src = "Power stable after 20 min".into();
        n.pages[0].items.push(t);
        n
    }

    fn stroke(x: f32) -> Stroke {
        Stroke { c: "#000000".into(), s: 2.0, k: String::new(), d: String::new(), g: 0, cut: 0, p: vec![Pt::new(x, 10.0), Pt::new(x + 5.0, 20.0)], rt: None }
    }

    #[test]
    fn time_formats() {
        assert_eq!(fmt_local(0, 0), "1970-01-01 00:00");
        assert_eq!(fmt_local(1_766_300_000_000, -300), "2025-12-21 01:53");
        assert_eq!(fmt_utc_ics(1_766_300_000_000), "20251221T065320Z");
    }

    #[test]
    fn markdown_round_trip() {
        let n = note();
        let md = to_markdown(&n, 0, &HashMap::new());
        assert!(md.contains("kind: experiment"));
        assert!(md.contains("project: dn/dT"));
        assert!(md.contains("Power stable after 20 min"));
        let (fm, _) = front_matter(&md);
        assert_eq!(fm.get("title").unwrap(), "Laser warm-up");
        let back = from_markdown("---\ntitle: Summary\n---\n# Summary\n\nFirst para\n\n$$\nx^2\n$$\n", 1, "f");
        assert_eq!(back.title, "Summary");
        assert_eq!(back.pages[0].items.len(), 2);
        assert_eq!(back.pages[0].items[1].kind, "math");
    }

    #[test]
    fn merge_keeps_both_sides() {
        let base = note();
        let mut a = base.clone();
        let mut b = base.clone();
        a.pages[0].strokes.push(stroke(1.0));
        b.pages[0].strokes.push(stroke(50.0));
        a.fields[1].v = "Done".into();
        b.tags.push("laser".into());
        let (m, c) = merge3(&base, &a, &b);
        assert_eq!(c, 0);
        assert_eq!(m.pages[0].strokes.len(), 2);
        assert_eq!(m.fields[1].v, "Done");
        assert_eq!(m.tags, vec!["laser".to_string()]);
        // same text changed on both → both kept
        a.pages[0].items[0].src = "A".into();
        b.pages[0].items[0].src = "B".into();
        let (m, c) = merge3(&base, &a, &b);
        assert_eq!(c, 1);
        assert_eq!(m.pages[0].items.len(), 2);
        // erase on one side survives
        let mut a2 = base.clone();
        a2.pages[0].strokes.push(stroke(1.0));
        let base2 = a2.clone();
        let mut b2 = base2.clone();
        b2.pages[0].strokes.clear();
        let (m, _) = merge3(&base2, &a2, &b2);
        assert!(m.pages[0].strokes.is_empty());
    }

    #[test]
    fn csv_and_plot() {
        let c = csv_parse("time,power\n0,1.0\n1,1.5\n2,2.0\n");
        assert_eq!(c.headers, vec!["time", "power"]);
        assert_eq!(c.cols[1][2], Some(2.0));
        let p = csv_plot("t\tv\n0\t1\n1\t2\n", 0, &[], 100);
        assert_eq!(p["series"][0]["pts"].as_array().unwrap().len(), 4);
        let big: String = (0..10000).map(|i| format!("{i},{}\n", (i % 7) as f64)).collect();
        let p = csv_plot(&big, 0, &[1], 200);
        assert!(p["series"][0]["pts"].as_array().unwrap().len() <= 400);
    }

    #[test]
    fn papers() {
        assert_eq!(find_doi("see https://doi.org/10.1364/OE.27.012345.").as_deref(), Some("10.1364/OE.27.012345"));
        let v: Value = serde_json::from_str(r#"{"message":{"DOI":"10.1/x","title":["The frequency comb"],"author":[{"given":"Ann","family":"Smith"}],"issued":{"date-parts":[[2024,3]]},"container-title":["Opt. Express"]}}"#).unwrap();
        let m = crossref_meta(&v);
        assert_eq!(m.key, "smith2024frequency");
        let b = bibtex(&m);
        assert!(b.starts_with("@article{smith2024frequency,"));
        let mut m2 = m.clone();
        m2.bibtex = "@article{Smith_2024, title={X}}".into();
        assert!(bibtex(&m2).starts_with("@article{smith2024frequency, title"));
    }

    #[test]
    fn ics() {
        let e = ics_event("u1", 0, 3_600_000, "Lab: warm-up, alignment", "notes", "", 0);
        assert!(e.contains("SUMMARY:Lab: warm-up\\, alignment"));
        assert!(e.contains("DTEND:19700101T010000Z"));
    }
}
