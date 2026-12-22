# Typography, Three-Line Tables, Biological Nomenclature & Citations

The numeric values and scientific examples below describe the bundled examples. Use the applicable school and discipline guidelines with an external template.

## 1. Script & Font Rules (`Err-8`)

- Chinese body prose: `宋体` (`SimSun`, `12 pt`), justified (`both`), exact `20 pt` line spacing, 2-character first-line indent (`480 dxa`).
- Headings: `黑体` (`SimHei`), bold, single ASCII space between numbering and title (`1.1 研究背景`, `Err-9`).
- All Latin letters, Arabic numerals, Greek symbols (`α`, `β`, `γ`, `μ`), `°C`, dashes, and English/formula parentheses MUST use `Times New Roman` (not SimSun/SimHei).
- Inside embedded vector artwork (`SVG`/`EMF`): sans-serif fonts (`Arial` / `黑体`, **minimum `6 号字` = `7.5 pt`** across all readable labels, at least `7.5 pt`, `10 pt` bold uppercase panel letters `A, B, C`).

Source: qualify checklist, 2026-05-07, items I-15/16, II-6 and V-5/6/15. `Err-6-TemperaturePercent` checks unwanted spaces before °C and %. `Err-15` checks g typography where mass or centrifugation meaning is explicit, otherwise requests review.

## 2. Punctuation, Units, Dashes & Polarity (`Err-2-11-12`, `Err-4-5-6`, `Err-7`, `Err-14`)

- **Chinese vs English punctuation**: Full-width punctuation in Chinese sentences (`，。；：（）“”、`); ASCII half-width in English prose, bibliography lists, and chemical formulas (`CO₂`, `(NH₄)₂SO₄`).
- **Enumerations vs Pairs**: Parallel genes/proteins use dunhao `、` (`TP53、MYC 和 KRAS`); equipment + vendor pairs in Materials & Methods use Chinese comma `，` (`P-2000，Sutter Instrument` or `PCR仪，Bio-Rad`); multiple subpanels cited in Chinese prose use Chinese comma `，` (`图 1.1 A，B，F 和 H`), never dunhao (`图 3.7 A、B`) or ASCII comma (`图 1.1 A, B`).
- **Spaces (`Err-14`)**: Space character follows the preceding script: use English half-width space after English/numerals (`50 mL`, `10 µL`, heading `1.1 研究背景`), and Chinese full-width space (`　`) when separating Chinese items (`姓名：XXX　性别：X`, `摘　要`, `目　录`, `致　谢`).
- **Units**: Standardize `L`, `mL`, `µL`/`μL` (never `uL`, `ug`, `uM`), distinguish `mM` vs `mm`; single half-width space between number and unit (`50 mL`, `10 µL`), **no space** before `%` or `°C` (`95%`, `37°C`); roman lowercase `g` for grams, italic lowercase *g* for relative centrifugal force (12,000 × <i>g</i>).
- **Experimental Procedure Time Units (`Err-7`)**: Choose **either** all Chinese (`周`, `天`, `小时`, `分钟`, `秒`) **or** all English abbreviations (`h/hr`, `min`, `s/sec`), never mixed in Materials & Methods / experimental procedures.
- **Dashes**: Hyphen `-` for compounds/position numbers (`3-甲基吡啶`, `氧-氢键`); en dash `–` for numeric/page ranges (`285–298`); em dash `—` for breaks/structural bonds (`—COOH`); tilde `~` for high-energy bonds.
- **Sequence Polarity**: Label `5′-` / `3′-` on nucleic acids and `N-` / `C-` on peptides/proteins.
- **Acronyms (`Layout-7`)**: Expand once in Chinese Abstract, once in English Abstract, and once at first mention in Main Body; never repeat full expansions within the same scope.

## 3. Three-Line Tables & Figure Captions (`Tbl-3Line`, `Fig-1..10`, `Acad-2`)

- **Three-Line Table Borders**: Top = `1.5 pt` (`w:sz="12"`), Bottom = `1.5 pt` (`w:sz="12"`), Header row bottom = `0.75 pt` (`w:sz="6"`), `left` / `right` / `insideH` / `insideV` = `nil`. Header row uses `<w:tblHeader/>` and `<w:cantSplit/>`.
- **Table Title (`TableTitle`, `11 pt` centered above table)**: Bold only **表 N.M 短题名**; notes (`TableNote`, `10.5 pt`) below table.
- **Figure Caption (`FigureCaption`, `11 pt` unbolded style default, justified below figure)**: Apply run-level bold ONLY to **图 N.M 短题名**, followed by regular detailed explanations of uppercase subpanels (`A`, `B`, `C`), sample size `n`, statistical test + *P*-value, and scale bars.
- **Adapted Literature Figures**: Place citation superscript/tag directly after caption title, and append `修改自 Author et al., Year。` at the **very end** of the caption.

## 4. Citation Systems (`--citation-style`)

### Option A: `nature` (Default)
- In-text: superscript numbers **before** punctuation (`……已有报道¹,²。`), zero exposed `ADDIN EN.CITE` fields.
- Reference list (`BibEntry`, `10.5 pt`, `16 pt` exact line spacing, justified, hanging indent):
  1. Space between initials (`S. F.`);
  2. `&` before final author (never `and`);
  3. Sentence-case article title;
  4. *Italic* title-case abbreviated journal name (`Nat. Rev. Mol. Cell Biol.`, exceptions: `eLife`, `iScience`);
  5. **Bold** upright volume number;
  6. En dash `–` in page range;
  7. No punctuation between page range and `(Year)`; the source example ends `285–298 (2017).`, so a final period is allowed, and **no DOI except on online-ahead-of-print / preprint entries lacking formal volume & page numbers** (`audit.forbid_published_doi`);
  8. The original checklist does not require English entries before Chinese entries; do not impose that language ordering.

### Option B: `gb7714`
- In-text: sequential `[1]`, `[1,2]`, `[1–3]` markers.
- Reference list (`BibEntry`): numbered `[1]`, uppercase or standard author list (`et al.` / `等`), article title followed by mandatory document type tag (`[J]`, `[M]`, `[D]`, `[C]`, `[R]`, `[EB/OL]`), journal name upright, year, volume(issue): start–end page.
