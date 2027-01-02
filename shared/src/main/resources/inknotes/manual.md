# InkNotes manual

Version 3 — handwriting notes, homework, a lab journal and papers, on the tablet, the phone and Windows, synced through your Nextcloud.

## Which app is this?
- This is **InkNotes 3**. The version shows at the top of this manual and in Settings.
- If you still have the first InkNotes (the one with **Aa / Σ / Auto** and a ✨ button at the top), that is the old 1.0 app. It is a separate app and does not sync.
- To bring old 1.0 notes over: in the old app make a backup file, then in InkNotes 3 open ☰ → **Restore** and pick that file. After that you can uninstall the old app.

## The screen
- **☰ (top left)** opens and closes the side panel: notebooks, folders, pages, search, Today's lab page, and links to Experiments, Papers, Import PDF, Train, Backup, Restore, Settings and this Manual.
- **Title** — tap the title at the top to rename the page. The page's folder in Nextcloud follows the title.
- **Toolbar** — pens, pencil, highlighter, eraser, lasso, text, colors, shapes, plus ⏱ Stamp, 🎙 Voice note, 📎 Attach and 📅 Today. It never moves. Choose which tools show in **Settings → Toolbar**; hidden ones are in the **⋯** at the end of the bar.
- **Details strip** (under the toolbar) — the page's fields and tags. Tap it to open or fold it away.
- **⊕ (top right)** — insert: text, formula, table, picture, PDF, voice recording, voice note, timestamp, attached file.
- **⋮ (top right)** — this page: history, move to folder, show/hide details, **Send to AI**, tidy, export PDF, share, delete, and the Manual.

On the phone the side panel covers the page; tap ☰ again (or pick a page) to close it.

## Notebooks, folders and pages
- The top-level folders are **notebooks**. Each has a type that decides what new pages look like:
  - 📓 **Notes** — ordinary pages.
  - 📐 **Homework** — pages with Course, Assignment and Due fields.
  - 🧪 **Lab** — a page per day (Lab/Days) and experiment pages (Lab/Experiments).
  - 📄 **Papers** — one page per paper, with the PDF to write on.
  - 📋 **Templates** — pages to copy from.
- **New page:** tap **+** in the side panel. Pick the kind (blank, experiment, homework, paper notes), today's lab day, a paper from a PDF, or a template.
- **New notebook or folder:** **+ Notebook or folder** under the folder list, or long-press a folder → **New folder inside**.
- **Notebook type:** long-press a notebook → Notebook type.
- **Move a page:** ⋮ → **Move to folder…**, or long-press it in the list.
- **Pin, save as template, delete:** long-press a page in the list. Deleted pages stay in a local trash for 30 days.
- **Tags** group pages across folders: type a word in "+ tag" in the details strip and press space.

## Writing
- Write with the S Pen; the side of the pen or the eraser end erases if your pen has one.
- **Scroll:** with 🔒 *2-finger scroll* one finger never draws marks you didn't mean; turn on ☝ *Finger draws* to write with a finger.
- **Lasso** to select ink or items, then move, resize, recolor, copy or convert.
- **Handwriting is only converted when you ask:** lasso the writing and choose Convert (text or formula). You can review each line before it replaces the ink. The ink is never changed on its own.
- **Formulas** are kept as LaTeX, for example $\frac{dn}{dT}$.

## Lab journal
- **🧪 Today's lab page** (side panel, or 📅 on the toolbar) opens the page for today, making it if needed.
- The day page lists **Worked on this day**: every experiment page you edited that day. Tap one to open it, or **+ New experiment**.
- **Experiment pages** have fields at the top: Project, Status (Planned / In progress / Done / Failed / On hold), Goal, Setup, Instruments, Sample, Conditions. Add your own with **+ field** (short, long or date).
- **Timestamps:** tap **⏱ Stamp** to write the current time on the page. When you leave a page you edited, a **Closed hh:mm** stamp is added. In the Markdown file each stamp starts a section, so the record reads in time order.
- **Everything stays editable.** The full edit history is kept (see History).
- **Calendar:** the 📅 button in the side panel shows a month; purple days have a lab page. Each lab day is also sent to your Nextcloud calendar as one event ("Lab: Laser warm-up, Alignment") covering your first and last edit — pick the calendar in Settings.

## Experiments and Papers tables
- Side panel → **Experiments** or **Papers**.
- Filter by text, project, status or tag. Tap a column title to sort.
- **Save view** keeps the current filters under a name (synced to your other devices).

## Templates
- Make any page a template: long-press it → **Save as template**. Its fields, text, ink and attachments are copied into new pages.
- Put a template of kind *Lab day* in Templates and every new day page starts from it.

## Papers
- **+ → Paper from PDF…** (or Papers → + New). The PDF pages are added to write and highlight on; the first page is your notes page.
- InkNotes looks for the DOI inside the PDF. If it can't find it, type the DOI in the details strip and tap **Look up**. Title, authors, year and journal fill in from Crossref, plus the publisher's BibTeX.
- **Copy BibTeX** or **Save .bib** for one paper; **Papers → Export BibTeX** for the whole list (or the filtered list). Cite keys look like *smith2024frequency*.

## Files and data
- **📎 Attach** adds any file to the page: CSV, data, scripts, images, PDFs, anything. The file is stored in the page's folder and syncs with it.
- Tap a file card on the page:
  - **CSV / TSV / TXT / DAT** → quick plot. Pick the x column and up to six y columns, or **Show table**. Large files are reduced for the plot, keeping spikes visible.
  - Images and PDFs → viewer. Text files → text view.
  - Anything else → **Open in another app**.

## Voice
- **🎙 Voice note** (toolbar or ⊕): speak; the words show at the bottom. **Add to page** puts them on the page under a 🎙 time stamp.
- **Mic in a field:** tap the 🎤 inside any field to dictate into it; tap again to stop.
- **Voice recording** (⊕) records audio that plays back with your ink.
- Speech uses Android's recognizer. It works offline if offline speech is downloaded in Android settings.

## Search
- The search box in the side panel looks through titles, fields, tags, typed and converted text, paper details, attachment names, and handwriting.
- Handwriting is read for search **only while the tablet is charging**. It never changes your ink.

## Edit history
- ⋮ → **Edit history…** lists saved versions: one each time you leave the page and every 10 minutes while writing.
- Pick one to see a summary, then **Restore this version**. The current version is kept too, so a restore can be undone.
- Kept: everything from the last 2 weeks, then one per day, then one per week after 6 months.

## Nextcloud sync
1. In Nextcloud (web): your picture → **Settings → Security → Devices & sessions** → name it "InkNotes" → **Create new app password**. Copy it.
2. In InkNotes: side panel → **Settings → Nextcloud sync**. Enter the server (e.g. `https://cloud.example.com`), your user name, the app password, and a folder name (default **InkNotes**).
3. Tap **Save & test**. Then pick the calendar for lab sessions, or "Don't log lab sessions".
4. Tap **Sync now**, or the ☁ button in the side panel.

How it behaves:
- Everything is on the device and works offline. It syncs every 15 minutes when online, after you leave a page, and when you tap ☁.
- The ☁ icon is crossed out until Nextcloud is set up; the line under it shows the last result.
- **Edited on two devices:** changes are merged. If the same text or field changed on both, both versions are kept side by side ("⟷ Other device's version") for you to pick. Another kind of file changed on both is kept twice, named "… (conflict date device)".
- In Nextcloud Files each page is a folder with **note.md** (readable Markdown with all the text and fields), **ink.json** (the handwriting), attachments and a hidden **.versions** folder.
- A Markdown file put into a folder there (for example a summary written by an AI) shows up as a new page.

## Send to AI
- ⋮ → **Send to AI** shares the page as Markdown — title, fields, tags, all text and the handwriting read for search — to any app, such as Claude.
- Because every page is a Markdown file in your Nextcloud folder, an AI assistant connected to that folder can read your notes and write summaries back as new pages.

## Backups
- Side panel → **Backup** saves a zip of everything (pages, files, history).
- **Restore** takes a backup zip, or an older InkNotes backup file. Pages already on the device are kept.

## InkNotes for Windows
- Install the .msi. Windows may warn because the installer isn't signed: **More info → Run anyway**.
- Your notes live in **Documents\\InkNotes**. Settings → enter the same Nextcloud details as on the tablet.
- It has pen, pencil, highlighter, eraser, text, formulas, fields, tags, DOI lookup, attachments, CSV plots, history, search, stamps, the lab day page and sync.
- Not on Windows yet: lasso, handwriting conversion and voice.
- **⋮ → Copy as Markdown (for AI)** copies the page for pasting into an AI chat; **Show note folder** opens the page's folder.

## Updates
- InkNotes checks GitHub for a newer build when it starts (at most twice a day) and offers it: **Update**, **Later** or **Skip this one**.
- Check any time: ⋮ → **Check for updates**, or **Settings → Check for updates**.
- **Android:** the first time, Android asks you to allow InkNotes to install apps — allow it, come back and tap **Update** again. The new version installs over this one; notes are not touched.
- **Windows:** **Update and restart** downloads the installer, saves your page, closes InkNotes and runs the installer.

## Troubleshooting
- **Sync says it was refused** — the user name or app password is wrong; make a new app password.
- **"Offline — will sync when the server is reachable"** — nothing is lost; it retries.
- **A file says "missing — will arrive with sync"** — it was added on another device and hasn't downloaded yet.
- **No calendar listed** — tap Save & test first; only calendars that accept events are shown.
- **Dictation stops** — Android ends speech after a long silence; tap the mic again.
