# Examples

| path | what |
|---|---|
| `java/` | Java programs over the three pipelines, and `UsageExamplesTest` (the usage tests of the library) |
| `data/malagasy-mini/` | an example language for the data-driven pipeline, in the layout a new language needs |

## Java

```bash
mvn -q install -DskipTests                     # from the library root, once
java -jar examples/java/target/nsa-examples-0.1.0-SNAPSHOT.jar pl letter.txt          # CheckText (pl or mg)
java -cp examples/java/target/nsa-examples-0.1.0-SNAPSHOT.jar org.madatalk.examples.NewLanguage
java -cp examples/java/target/nsa-examples-0.1.0-SNAPSHOT.jar org.madatalk.examples.HttpCheck 8090
java -cp examples/java/target/nsa-examples-0.1.0-SNAPSHOT.jar org.madatalk.examples.TrainDetectors detectors pl mg examples/data/malagasy-mini
curl --data-binary @letter.txt "http://127.0.0.1:8090/check?lang=pl"
```

The jar names its dependencies in `target/lib/` (copied by `mvn package`). The library logs through SLF4J; add a
binding such as `slf4j-simple` to the classpath to see what it loads and trains.

## The example language

`data/malagasy-mini` is a slice of the Malagasy data under its own key (`malagasy-mini`): 15 categories, the
function words, the corpus dictionary, every 60th line of the foreign word lists, the brands and two-word injection
phrases. It shows the layout and every optional file; it is too small to be a good classifier (a Malagasy control
text reads 24% native with it). To start your own language, copy the directory and replace each file:

| file | format |
|---|---|
| `categories.txt` | one category name per line |
| `words/<category>.csv` | `word,gloss` per line |
| `foreign_words.txt` | `word<TAB>lang1,lang2` per line, without the language's own words |
| `function_words.txt`, `dictionary.txt`, `brands.txt` | one entry per line |
| `injection_phrases.txt` | one phrase per line, matched on whole words, case-insensitively |

Only `categories.txt` and `words/` are required; `NewLanguage.config` switches each other stage on when its file is
there. `TrainDetectors detectors <your-dir>` makes the language's detectors ahead of time (the README, "Detectors").

See `SOURCES.txt` for where each file of the example comes from and its license (CC BY-SA 4.0).
