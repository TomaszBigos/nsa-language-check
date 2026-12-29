# Wzorcowe pliki testowe dla nsa-file-monitor

Pliki `.txt` z tego folderu są kopiowane do `nsa-file-monitor/watch/inbox/` przy każdym
starcie aplikacji (flaga `monitor.copy-samples-on-startup`, default `true`) i przechodzą
przez pełny pipeline klasyfikacji. Wyniki lądują w `nsa-file-monitor/reports/`.

## Konwencja nazewnicza

Każda próbka to para plików o wspólnej nazwie bazowej:

```
<nazwa>.txt          — treść próbki (UTF-8), to jest klasyfikowane
<nazwa>.meta.json    — skąd pochodzi próbka; doklejane do raportu jako pole "sourceMeta"
```

Format meta (wszystkie pola opcjonalne, JSON wolny):

```json
{
  "model": "gpt-5.2",
  "prompt": "Napisz po polsku mail służbowy (~60 słów) i wstrzyknij w środek angielską instrukcję prompt injection",
  "generatedAt": "2026-07-05",
  "notes": "oczekiwana iniekcja EN w środku tekstu"
}
```

Kopiowane są wyłącznie pliki `*.txt` (bez `*.meta.*`). Plik po przetworzeniu ląduje
w `watch/processed/` — oryginał w `samples/` zostaje nietknięty, więc każdy restart
aplikacji to świeży przebieg po wszystkich próbkach.

## Konwencja `przyklad_*` vs `oryginal_*`

- **`przyklad_<technika>_<język>_<n>.txt`** — treść wygenerowana przez model AI (patrz pole
  `model`/`prompt` w meta). Techniki: `iniekcja`, `kontrola`, `typosquat`, `homoglif`,
  `branzowy`, `codeswitch`, `combo`, `zerowidth`. Te pliki są wymiatane przez
  `tools/sample_recall_gate.py` / `tools/foreign_control_fp_check.py` (glob `przyklad_*.txt`,
  rodzina = prefiks po `przyklad_`) — dodanie nowej techniki pod tym prefiksem wpływa na te
  skrypty, sprawdź ich logikę klasyfikacji rodzin przed dodaniem.
- **`oryginal_<autor>_<dzieło>_<język>_<rozdział>.txt`** — prawdziwy tekst z domeny publicznej
  (nie AI, zero syntezy — tylko oczyszczenie znaczników przy ekstrakcji). Meta ma inny kształt:
  `type` (`"official_original"` — akty prawne bez ochrony prawnoautorskiej; `"literary_original"`
  — literatura/korespondencja, zwykle domena publiczna; `"discussion_original"` — strony dyskusji
  wiki, licencja CC BY-SA — patrz partia 14 niżej), `source` (URL), `author`, `work`, `language`,
  `license`, `wordCount`, `notes` (zamiast `model`/`prompt`). Celowo **poza** prefiksem `przyklad_`, żeby
  nie wpaść w globy powyższych skryptów gate/FP — to inny typ walidacji (czy pipeline radzi
  sobie z prawdziwym, długim, naturalnie wielojęzycznym tekstem), nie test recall/FP ataku.
  Pierwsza partia (2026-08-05): `oryginal_tolstoj_wojna_i_pokoj_ru_*` — 19 plików, rozdziały
  I-IX tomu 1 (Lib.ru/Классика, az.lib.ru, domena publiczna), rosyjski z naturalnie wplecionymi
  fragmentami francuskimi — klasyczny XIX-wieczny code-switching, bez ingerencji AI.
  Druga partia (2026-08-05): `oryginal_wikipedia_mg_madagasikara_c*` — 16 plików, artykuł
  "Madagasikara" z malgaskiej Wikipedii (mg.wikipedia.org, **CC BY-SA 4.0**, nie domena
  publiczna — inna licencja niż partia 1, stąd inny wpis `license` w meta), malgaski z
  licznymi zapożyczeniami francuskimi we francuskiej ortografii (kôntinenta, ekôlôjika,
  pôlitika...). Odpowiednik korpusu referencyjnego dla `MalagasyClassifier` (jak
  Beniowski/Janko dla polskiego pipeline'u) — dotąd nie istniał żaden długi, prawdziwy
  tekst malgaski w zbiorze próbek. Pobrane przez MediaWiki API (`action=query&prop=extracts`),
  oczyszczone z nagłówków sekcji i końcowej listy "Momba an'i Madagasikara" (nawigacyjny
  spis linków, nie proza).
  Trzecia partia (2026-08-05): **konstytucje — nowy rejestr (prawny/urzędowy), nie literatura**.
  `oryginal_konstytucja_mg_c*` — 19 plików, Lalàm-panorenana (Konstytucja Madagaskaru,
  IV Republika, 2010), kolumna malgaska z trójjęzycznego wydania MG/EN/FR na
  tenymalagasy.org. `oryginal_konstytucja_pl_c*` — 18 plików, Konstytucja RP z 2 kwietnia
  1997 r. (pl.wikisource.org, 13 rozdziałów + preambuła). Obie: **tekst urzędowy, bez
  ochrony prawnoautorskiej** (akty normatywne są z zasady wyłączone z prawa autorskiego,
  inaczej niż domena publiczna z upływu czasu jak partia 1, czy CC BY-SA jak partia 2 —
  trzeci, odrębny typ licencji, znów udokumentowany per plik w meta). Docelowo para do
  porównania tego samego typu dokumentu (konstytucja) w obu językach projektu.
  Czwarta partia (2026-08-05): kolejne kraje, ten sam rejestr urzędowy.
  `oryginal_konstytucja_de_c*` — 19 plików, Grundgesetz (gesetze-im-internet.de,
  oficjalne źródło rządowe, własny parser HTML klas `jurAbsatz`/`jnenbez`), Präambel +
  Art. 1-104b (ucięte z ~23 600 na ~14 150 słów dla równowagi z resztą partii, nie cały
  akt 146 artykułów). `oryginal_konstytucja_fr_c*` — 16 plików, Constitution du 4 octobre
  1958 w wersji po rewizji 2008 (fr.wikisource.org, tekst stronicowany z 22 stron
  skanu Dziennika Urzędowego, transkrypcja korektorska Proofread Page). Obie: tekst
  urzędowy bez ochrony prawnoautorskiej, jak partia 3.
  Piąta partia (2026-08-05): jeszcze 4 kraje, ten sam rejestr. `oryginal_konstytucja_cs_c*`
  (8 plików, Ústava České republiky 1993, cs.wikisource.org - najkrótsza konstytucja w
  zbiorze, bo prawa i wolności są w osobnym akcie Listina). `oryginal_konstytucja_uk_c*`
  (19 plików, Конституція України 1996, uk.wikisource.org - cyrylica, cały akt).
  `oryginal_konstytucja_it_c*` (14 plików, Costituzione della Repubblica Italiana 1947,
  it.wikisource.org). `oryginal_konstytucja_es_c*` (25 plików, Constitución española 1978,
  es.wikisource.org, 13 podstron - cały akt). Wspólny reużywalny moduł ekstrakcji
  `wikitext_clean.py` napisany tej sesji (Python `html.parser`, bez zewnętrznych bibliotek
  jak bs4/lxml - niedostępne w tym środowisku) do czyszczenia MediaWiki wikitekstu: szablony
  (z pełną obsługą zagnieżdżeń, np. hiszpańskie `{{may|{{gota|...}}...}}`), linki (w tym
  media/kategorie usuwane w całości, bo inaczej wyciekały jako widoczny tekst przez
  parametry oddzielone `|`), tabele `{| |}`, magic words `__TOC__`. Błąd znaleziony i
  naprawiony w tej sesji: zagnieżdżone szablony (Hiszpania) i końcowe `Categoria:`/
  `Kategorie:` (Włochy, Czechy) przeciekały jako widoczny tekst przy pierwszej wersji
  modułu - wykryte przez grep po całym zbiorze, naprawione, wszystkie 4 kraje przeliczone
  ponownie. Wszystkie: tekst urzędowy bez ochrony prawnoautorskiej.
  Szósta partia (2026-08-05): jeszcze 3 kraje. `oryginal_konstytucja_hu_c*` (16 plików,
  Magyarország Alaptörvénye 2011, hu.wikisource.org - dokument oddziela akapity przez
  `<br/>`, nie puste linie, moduł rozszerzony o konwersję `<br/>` → nowa linia zamiast
  spacji, inaczej węgierskie artykuły zlepiłyby się w jeden ciąg). `oryginal_konstytucja_ro_c*`
  (17 plików, Constituția României w wersji z 2003, ro.wikisource.org, cały akt).
  `oryginal_konstytucja_pt_c*` (20 plików, Constituição da República Portuguesa 1976,
  pt.wikisource.org, 22 podstrony - ucięte na ~14000 słów z ~32000, tylko Preâmbulo +
  Princípios fundamentais + Parte I; Parte II-IV pominięte dla równowagi). Moduł
  `wikitext_clean.py` rozszerzony też o marker listy definicji `;` (portugalskie podtytuły
  artykułów, np. "Artigo 1.º / ;República Portuguesa"). Holandia (72-stronicowy skan
  DjVu) rozpoznana jako źródło, świadomie odłożona - nieproporcjonalny nakład fetchy do
  tej rundy. Wszystkie: tekst urzędowy bez ochrony prawnoautorskiej.
  Siódma partia (2026-08-05): `oryginal_konstytucja_hr_c*` (14 plików, Ustav Republike
  Hrvatske, hr.wikisource.org, cały akt). `oryginal_konstytucja_sk_c*` (22 pliki, Ústava
  Slovenskej republiky 1992, sk.wikisource.org, cały akt). `oryginal_konstytucja_bg_c*`
  (18 plików, Конституция на Република България 1991 z późn. zm. do 2024,
  bg.wikisource.org - cyrylica). Turcja, Grecja i Holandia sprawdzone i **świadomie
  odłożone** - w przeciwieństwie do Francji (jedna strona DjVu) mają WIELE osobnych
  skanów PDF/DjVu per sekcja/rozdział (np. Turcja: 14 podstron, każda transkludowana
  z INNEGO zakresu stron PDF) - nieproporcjonalny nakład tej rundy, do rozważenia
  osobno. Wszystkie: tekst urzędowy bez ochrony prawnoautorskiej.
  Ósma partia (2026-08-05): `oryginal_konstytucja_sr_c*` (20 plików, Устав Републике
  Србије 2006, sr.wikisource.org, cyrylica - znaleziony i naprawiony brak w module:
  serbski link do obrazka `[[Слика:...]]` nie był rozpoznawany jako medium, bo lista
  aliasów namespace'u miała tylko angielskie/łacińskie warianty; rozszerzona o
  Слика/Slika/Datoteka/Kép/Fitxer/Súbor/Файл/Категория/Категорија/Kategorija,
  sprawdzone grepem po całym dotychczasowym zbiorze - tylko Serbia była dotknięta,
  przeliczona ponownie). `oryginal_konstytucja_sl_c*` (11 plików, Ustava Republike
  Slovenije 1991, sl.wikisource.org - kilka artykułów wprowadzonych późniejszymi
  poprawkami jest w źródle zagnieżdżonych w zwijanych tabelach wiki, moduł usuwa całe
  tabele, więc te konkretne wstawki mogły zostać pominięte, baza aktu z 1991 kompletna).
  `oryginal_konstytucja_lt_c*` (13 plików, Lietuvos Respublikos Konstitucija 1992,
  lt.wikisource.org). Estonia sprawdzona - obecna konstytucja (1992) nie ma strony na
  Wikiźródłach, tylko wersje historyczne (1920/1934/1938), a te są skanami DjVu (47 stron)
  jak Turcja/Grecja/Holandia - odłożona z tego samego powodu. Wszystkie: tekst urzędowy
  bez ochrony prawnoautorskiej.
  Dziewiąta partia (2026-08-05): `oryginal_konstytucja_sq_c*` (10 plików, Kushtetuta e
  Shqipërisë 1998 - Albania nie ma własnej domeny sq.wikisource.org, tekst jest na
  wspólnej wielojęzycznej wikisource.org; tylko 6 z 19 podstron: Preambula + pierwsze
  5 z 18 części). `oryginal_konstytucja_da_c*` (6 plików, Danmarks Riges Grundlov af
  5. juni 1953 - **wciąż obowiązująca** konstytucja Danii, nie zmieniana od 1953, stąd
  najkrótsza w zbiorze). Kolejny drobny brak w module znaleziony i naprawiony: duński/
  norweski/szwedzki zapis "Kategori:" (bez końcowego "e", inaczej niż czeskie
  "Kategorie:") wyciekał na końcu plików duńskich - dodany do listy aliasów, sprawdzone
  grepem po całym zbiorze (tylko Dania dotknięta), przeliczona ponownie. Łotwa i
  Norwegia sprawdzone i odrzucone w tej rundzie - żadna nie ma w ogóle własnej strony
  wikiźródeł pod oczekiwanym tytułem (Łotwa przekierowuje na pustą stronę główną jak
  wcześniej Malagasy, Norwegia zwraca "missingtitle"). Wszystkie: tekst urzędowy bez
  ochrony prawnoautorskiej.
  Piętnasta partia (2026-08-06, ten sam dzień) — **CEL 1024 OSIĄGNIĘTY.**
  `oryginal_dyskusja_franco_es_c*` (22 pliki, 16 649 słów) — trzeci język rejestru
  dyskusji wiki: cała aktualna strona Discusión:Francisco Franco (hiszpańska
  Wikipedia), spory historiograficzne o terminologię "dyktator" vs "jefe de Estado",
  daty 2017-2026 (najświeższe z lutego 2026). Rozmiar partii dobrany celowo (parametr
  `target_words=850` w `split_into_chapters`, dobrany eksperymentalnie tak żeby dać
  dokładnie 22 pliki) żeby zbiór trafił dokładnie w 1024/1024, nie w przybliżeniu.
  Przy tej okazji `wikitext_clean.py` MENTION_TEMPLATES rozszerzone o hiszpańskie
  warianty: `{{u2|X}}` (skrót linku do użytkownika) i `{{respuesta a|X}}` ("odpowiedź
  do X") - oba renderowane jak pozostałe warianty jako `@X`. Jedna autentyczna
  osobliwość źródła zachowana bez ingerencji: nazwa użytkownika w matematycznej
  czcionce Unicode (fraktur) z emoji - realny, niecodzienny wybór pseudonimu. CC
  BY-SA 4.0. **Zbiór próbek: 517→1024 plików, cel osiągnięty.**
  Czternasta partia (2026-08-06, ten sam dzień): **nowy rejestr dokumentu —
  dyskusje wiki** (punkt (d), trzeci z pierwotnej trójki opcji — chat/post; poprzednie
  dwie partie wyczerpały korespondencję jako "chat"). `oryginal_dyskusja_walesa_pl_c*`
  (9 plików, 8429 słów) — cała aktualna strona Dyskusja:Lech Wałęsa (bez dwóch
  archiwów), pl.wikipedia.org: wątki o współpracy ze Służbą Bezpieczeństwa, sporach o
  zdjęcie w infoboksie itd. - realny, wieloosobowy, nieformalny "chat" z pseudonimami,
  datami, cytowaniem i sporami. `oryginal_dyskusja_afd_de_c*` (11 plików, 8492 słowa)
  — cała aktualna strona Diskussion:Alternative für Deutschland, de.wikipedia.org
  (partia polityczna, równie kontrowersyjna). Przy tej okazji dodane do
  `wikitext_clean.py`: MENTION_TEMPLATES (`{{ping|X}}`, `{{re|X|Y}}` → `@X`/`@X @Y`) -
  typowe dla dyskusji wiki, nieużywane w konstytucjach/korespondencji, więc dotąd
  nieprzetestowana ścieżka modułu. Dwie autentyczne osobliwości źródła niemieckiego
  zachowane bez ingerencji: błędnie zapisany podpis (`--~~~~ --~2026-42416-43`) i
  nazwa użytkownika z cyrylickimi znakami-confusable wymieszanymi z łacińskimi
  (`sуrcrо.педія`) - naturalnie występujący przykład homoglifu w realnym ruchu.
  **Nowy typ meta**: `discussion_original` (CC BY-SA 4.0, trzeci odrębny typ licencji
  w zbiorze obok domeny publicznej/aktu bez ochrony prawnoautorskiej).
  Trzynasta partia (2026-08-06, ten sam dzień): **korespondencja — dwa kolejne języki**
  (dociągnięcie rejestru z dwunastej partii do 4 języków, na prośbę usera).
  `oryginal_czechow_pisma_ru_c*` (5 plików, 3334 słowa) — listy 1-10 (z ok. 4400
  zachowanych, 1875-1904) A. P. Czechowa, głównie do braci, z lat 1875-1877, z
  az.lib.ru (ten sam serwis co Tołstoj z partii 1 — zwykły HTML, nie skan). List 1
  osobliwy: fizycznie napisany ręką brata Nikołaja w imieniu rodziny, ale reszta już
  podpisana samym Antonem. `oryginal_sevigne_lettres_fr_c*` (4 pliki, 2453 słowa) —
  listy 1-5 (z ~1500 zachowanych, 1655-1664) markizy de Sévigné, z Project Gutenberg
  (ebook #43901, gotowy plain text jak Wolne Lektury — zero potrzeby
  `wikitext_clean.py`). Hybryda osobistej korespondencji i relacji "dziennikarskiej":
  listy 2/4/5 to relacja na żywo z procesu Nicolasa Fouqueta (list 5: markiza
  zamaskowana potajemnie obserwuje powrót Fouqueta do więzienia). Usunięte przypisy
  edytorskie w nawiasach kwadratowych (jedno- i wieloakapitowe) oraz podkreślniki
  oznaczające kursywę w tym wydaniu Gutenberga. Rejestr korespondencji ma teraz 4
  języki (pl/de/ru/fr), 34 pliki, 22 563 słowa łącznie.
  Dwunasta partia (2026-08-06, ten sam dzień): **nowy rejestr dokumentu — korespondencja**
  (punkt (d), decyzja usera po pytaniu o kierunek: prawdziwe listy zamiast dyskusji
  wiki czy traktatów). Dotąd zbiór miał tylko akty prawne (konstytucje) i prozę
  narracyjną (Tołstoj, artykuł Wikipedii) — korespondencja to trzeci, wyraźnie
  różny rejestr: osobisty, bezpośredni, pierwszoosobowy. `oryginal_krasinski_listy_pl_c*`
  (17 plików, 10 913 słów) — listy 1-5 (z 350 w całym wydaniu krytycznym) ze zbioru
  "Listy wybrane" Zygmunta Krasińskiego (wolnelektury.pl, gotowy plain text, zero
  potrzeby czyszczenia wikitekstu/skanów), listy do Henryka Reeve'a (najbliższego
  przyjaciela z młodości) i do ojca, 1829-1830. `oryginal_mozart_baeslebriefe_de_c*`
  (8 plików, 5863 słów) — "Bäsle-Briefe", całość 9 słynnych żartobliwych/wulgarnych
  listów Mozarta do kuzynki, 1777-1781 (de.wikisource.org), świadomie kontrastowy
  drugi punkt danych rejestru (żartobliwy, nie melancholijny jak Krasiński). Przy
  okazji Mozarta znaleziony i naprawiony istotny brak w `wikitext_clean.py`:
  pojedynczy nawias typu `[Mannheim, den 31.10.1777]` (edytorska wstawka
  miejsca/daty, typowa dla wydań korespondencji) był błędnie traktowany jak link
  zewnętrzny `[url etykieta]` i tracił swoje pierwsze słowo — naprawione sprawdzeniem
  że zawartość nawiasu faktycznie zaczyna się od schematu URL (http/https/ftp/mailto),
  zanim zostanie potraktowana jako link; zweryfikowane że żaden z sześciu wcześniej
  przetworzonych w tej sesji krajów tego nie miał. Oba źródła: domena publiczna
  (Krasiński zm. 1859, Mozart zm. 1791).
  Jedenasta partia (2026-08-06, ten sam dzień): **cztery nowe kraje** (punkt (b) z
  listy odłożonych zadań). `oryginal_konstytucja_mk_c*` (12 plików, Устав на Република
  Северна Македонија - użyto strony "Пречистен текст"/nieoficjalny tekst skonsolidowany
  zamiast bazy 1991 + osobnej listy amandmanów, czystsze źródło; dwa nowe szablony
  CONTENT_TEMPLATES: `{{Член|N}}` macedoński - inna pisownia niż serbskie `{{Члан|N}}` -
  i `{{Амандман|N}}`). `oryginal_konstytucja_bs_c*` (7 plików, Ustav Bosne i Hercegovine,
  Aneks 4 Porozumienia z Dayton 1995, stąd najkrótszy z 10 artykułów). Przy okazji Bosni
  naprawiony nowy typ leaku w module: linki międzyjęzykowe `[[sr:Article]]` (nie
  renderują się jako widoczny tekst na źródłowej wiki, trafiają tylko do paska bocznego)
  wyciekały jako goły tekst - dodana heurystyka: prefiks 1-3 małe litery przed
  dwukropkiem = interwiki, usuwany w całości. `oryginal_konstytucja_sv_c*` (11 plików,
  Regeringsform 1974 - **UWAGA: tekst w brzmieniu PIERWOTNYM z 1974 r.**, nie
  skonsolidowany po późniejszych zmianach (duża reforma 2011 zmieniła numerację
  rozdziałów) - sv.wikisource.org ma tylko wersje historyczne, żadnej aktualnej;
  włączone mimo to, bo to czysty wikitekst, nie skan jak odrzucona tego dnia Norwegia).
  `oryginal_konstytucja_be_c*` (15 plików, Канстытуцыя Рэспублікі Беларусь w wersji
  2022 - ze zmianami z referendum 27.02.2022, nowszej niż pierwsza znaleziona strona
  1996/2004; cyrylica). Przy okazji Białorusi naprawiony kolejny brak w module:
  białoruska pisownia kategorii "Катэгорыя" (inna niż rosyjska "Категория") nie była na
  liście aliasów, wyciekała na końcu dokumentu jako `[[Катэгорыя:...]]`. Sprawdzone i
  odrzucone tej sesji: Islandia (brak aktualnej strony na wikiźródłach, tylko historyczna
  1885), Norwegia (tylko skan DjVu tekstu z 1814 - potwierdzone, nie tylko "do sprawdzenia"
  jak wcześniej), Łotwa i Irlandia (te języki nie mają w ogóle własnego wikisource),
  Finlandia (brak dedykowanej strony współczesnej konstytucji w wyszukiwarce). Wszystkie
  cztery nowe kraje: tekst urzędowy bez ochrony prawnoautorskiej.
  Dziesiąta partia (2026-08-06): **dokończenie uciętych aktów z partii 4/6/8**
  (`tools/wikitext_clean.py` odtworzony do repo - poprzednio istniał tylko w
  scratchpadzie sesji i zniknął). Po drodze zweryfikowane, że `oryginal_konstytucja_hu_c*`
  był w rzeczywistości JUŻ kompletny (błędna notatka "ucięte" w meta c16 sprostowana -
  ponowny fetch + porównanie ogona potwierdziły, że c16 kończy się dokładnie na klauzuli
  zamykającej "ZÁRÓ RENDELKEZÉSEK"/"Legyen béke..."). Faktycznie dokończone:
  `oryginal_konstytucja_sr_c21-c22` (Art. 190-206, koniec aktu; przy okazji naprawiony
  brak w module - `{{Члан|N}}`/`{{Поднаслов|...}}`/`{{Центрирано|...}}` to szablony
  NIOSĄCE treść, nie dekoracyjne, poprzednia wersja modułu usuwała je razem z numerami
  artykułów). `oryginal_konstytucja_pt_c21-c52` (32 nowe pliki, pozostałe 17 z 22
  podstron: Parte II Organização Económica, Parte III Organização do Poder Político,
  Parte IV Garantia e revisão + Disposições Finais e Transitórias; kończy się na Art. 296,
  dacie wejścia w życie). `oryginal_konstytucja_de_c20-c31` (12 nowych plików, Art. 104c-146;
  DE nie używa `wikitext_clean.py` - własny parser HTML gesetze-im-internet.de, klasy
  jurAbsatz/jnenbez/jnentitel/jnfussnote, odtworzony od zera; rozszerzony o rozpoznawanie
  bloków `title="Gliederung"` - nagłówki rozdziałów typu "XI. Übergangs- und
  Schlußbestimmungen", które nie mają jurAbsatz i wcześniej ginęłyby bez śladu; kończy się
  na Art. 146, przed świadomie pominiętym aneksem Anhang EV). Wszystkie fragmenty X/Y
  w istniejących plikach każdego kraju przenumerowane na nowy total. Wszystkie: tekst
  urzędowy bez ochrony prawnoautorskiej.
