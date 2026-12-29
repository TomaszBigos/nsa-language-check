# Maintaining the library

For whoever takes the library over. The README says what the library does; this file says how to change it without
breaking what it promises.

## What the library promises

1. **Pinned answers.** Every answer of the samples, both matchers and the edge-case words is pinned by a golden file:

   | pipeline | golden file | test |
   |---|---|---|
   | Polish | `nsa-polish/src/test/resources/golden/polish.tsv` | `PolishGoldenTest` |
   | Malagasy | `nsa-malagasy/src/test/resources/golden/malagasy.tsv` | `MalagasyGoldenTest` |
   | any language | `nsa-language/src/test/resources/golden/language.tsv` | `LanguageGoldenTest` |

   A digest is the first 64 bits of SHA-256 of the answer's canonical text (`GoldenFile.canonical`): every field in
   declaration order, so a new field changes every digest.
2. **Fast paths equal their definition.** Every index and prefilter has a test against the plain loop it replaces.
3. **Fail closed.** A switched-on stage whose data file is missing or empty stops the classifier from being
   created; it never runs with an empty list.
4. **Deterministic.** No decision depends on the iteration order of a hash set or map (`Set.of`, `Map.of` and
   `HashMap` iterate differently at each start): ties are broken by an explicit key. Case changes use `Locale.ROOT`
   (the `forbiddenapis` check fails the build otherwise).

## Making a change

1. Change the code and run `mvn verify`. A golden test that fails shows which inputs changed.
2. If the change of answers is intended, regenerate the file and commit it with the change; its diff is the list
   of inputs that moved:

   ```bash
   mvn -pl nsa-polish test -Dtest=PolishGoldenTest -Dgolden.update=true
   ```
3. A new configuration key goes into the `*Config` defaults (with a range when it is a number).
4. A faster path for an existing step needs a test comparing it with the plain version on many random inputs, and
   the golden files must not change.

## Where things are

| step | where |
|---|---|
| detectors, matching, indexes | `nsa-core/.../org/madatalk/nsa/` |
| the category datasets, `Language` | `nsa-core/.../nsa/data/LanguageDataset.java` |
| shared pipeline parts | `nsa-core/.../nsa/pipeline/` |
| Polish word stages / document | `PolishWordClassifier`, `PolishDocumentClassifier` |
| Malagasy word stages / document | `MalagasyWordClassifier`, `MalagasyDocumentClassifier` |
| any language | `nsa-language/.../LanguageWordClassifier`, `LanguageDocumentClassifier` |
| public API | `PolishClassifier`, `MalagasyClassifier`, `LanguageClassifier` and their `*Config` |

## Adding a stage or a language

- **A new language without new stages:** a data directory for `nsa-language` (README, "A new language"). Measure it
  on real text of the language and on text in its neighbours (see "Measuring" below); the word lists decide the
  quality.
- **A new stage for a bundled pipeline:** word or document classifier, its config key, then the golden files
  (intended change).
- **A dedicated pipeline for a new language** (own morphology, own rules): copy `nsa-language` as the starting point,
  not one of the bundled pipelines — it has no language-specific stages to remove. Give it its own golden file.

## Data

- `data/<language>/` holds what the data jars package (the include lists in `nsa-data-*/pom.xml`).
  `data/README.md` says what each file is.
- Several lists are **generated** by the research repository's builders (the injection patterns, the brand lists,
  the short-foreign list, the loanword exclusions, the warm-up words): regenerate them there rather than editing them
  by hand, or the split of sample authors into training and test sets no longer holds.
- Licenses: `data/<language>/THIRD_PARTY_NOTICES.txt`. The data is CC BY-SA 4.0 for most word lists, BSD-3-Clause
  for PoliMorf.

## Measuring

- Correctness: the golden files and the usage tests.
- Speed: `nsa.cache-dir` holds trained detectors (the first start of a configuration trains them, seconds to a minute);
  `verdict-cache.size` remembers word verdicts across documents. Measure with a warm detector cache and the
  verdict cache off (`verdict-cache.size=0`) to see the classification work.
- Quality: the research repository has the gates (corpora of each language, attack samples by external models,
  controls); a change of the word stages should be measured there before the golden files are regenerated.

## Releasing

- Version `0.1.0-SNAPSHOT` in every `pom.xml`; nothing is on Maven Central yet.
