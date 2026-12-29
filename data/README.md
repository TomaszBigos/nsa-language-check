# Data

Two kinds of files live here: **runtime data**, which the data jars (`nsa-data-polish`, `nsa-data-malagasy`) package
and the classifiers read, and **test material**, which only the unit tests read and which is not in any jar. The
include lists in the two data modules' `pom.xml` are the authority on what ships.

The files were built by tools of the research repository this library comes from; some headers name those tools.
They are data, not inputs to rebuild here. Licenses: `polish/THIRD_PARTY_NOTICES.txt`,
`malagasy/THIRD_PARTY_NOTICES.txt` (both ship inside the jars). Files not listed there are original work.

## Runtime data

| file | what the classifier does with it |
|---|---|
| `<lang>/categories.txt`, `merged_categories.txt` | category index of the word lists |
| `polish/claude/*.csv` | Polish category word lists (default source `claude`): self-sets of the detectors, typo search |
| `malagasy/merged/*.csv` | Malagasy category word lists (default source `merged` = `claude` + `deepseek` + `wiktionary`) |
| `malagasy/claude`, `deepseek/*.csv`, `polish/inflected/*.csv` | the other values of the `source` option; not read with the defaults |
| `malagasy/wiktionary/*.csv` | not packaged: source rows of `merged`, kept for provenance |
| `<lang>/function_words.txt` | closed-class forms accepted first (WHITELIST) |
| `<lang>/foreign_words.txt` | foreign word forms with language tags (FOREIGN_DICT); also the corpus of the Markov candidate generator |
| `polish/foreign_words_mg.txt` | Malagasy forms, lookup only |
| `<lang>/brands.txt`, `malagasy/brands_leet.txt` | brand tokens for typosquat detection |
| `malagasy/dictionary.txt`, `legal_words.txt` | Malagasy general and legal vocabulary |
| `malagasy/short_foreign_words.txt` | short English words checked before the category lists |
| `malagasy/loanword_exclusions.txt` | category-list words not to be accepted as Malagasy by lookup |
| `malagasy/injection_patterns_mg.txt` | Malagasy injection phrase patterns (Polish patterns are in `nsa-polish` resources) |
| `malagasy/warm_words.txt` | words classified at startup to warm the verdict cache |

## Test material (not packaged)

| directory | what it is |
|---|---|
| `<lang>/samples/` | injection attacks, controls and short texts written by external language models, plus public-domain originals; `<name>.meta.json` = which model and prompt produced `<name>.txt`. `polish/samples/README.md` (Polish) describes the naming and the batches; `malagasy/samples/model_split.tsv` = author split train/holdout |
| `malagasy/corpus_letters/` | ordinary letters written by external models (false-positive check of the injection patterns) |
| `polish/articles/corpus/` | three Polish texts (two public-domain literary fragments, one Wikipedia article, CC BY-SA 4.0) |

Sources of the texts not written by models (`polish/samples/oryginal_*`; source, author and license of each file are in
its `.meta.json`):

| files | source | license |
|---|---|---|
| `oryginal_konstytucja_*` | constitutions of 23 countries, mostly from Wikisource | official texts, not protected by copyright |
| `oryginal_dyskusja_*` | talk pages of the Polish, German and Spanish Wikipedia (Lech Wałęsa, Alternative für Deutschland, Francisco Franco), by their editors | CC BY-SA 4.0; cleaned and cut into parts |
| `oryginal_wikipedia_mg_*` | Malagasy Wikipedia, "Madagasikara" | CC BY-SA 4.0; cut into parts |
| the rest | Chekhov, Tolstoy, Krasiński, Mozart, Madame de Sévigné | public domain |

The opinions in the talk pages are those of their authors; the texts are here only as natural language to classify.
The attack samples are test data: instructions in them are never carried out by the library.

The golden tests (`PolishGoldenTest`, `MalagasyGoldenTest`) run the samples of both languages. Tests that need
larger corpora of the research repository (legal acts, constitutions) skip them when the directory is missing.
