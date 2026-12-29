"""The lexicographer: turns the material into the files of a language directory (the format of `nsa-language`).

Every list obeys the rules learned in the source project:
- a list is built from TRAIN only, never from the text a gate measures;
- words the model writes are checked against the corpus (attested or not) and against the foreign lists — a
  category dataset written by a model was ~30% French/English in the Malagasy pipeline;
- the foreign lists must not contain the language's own words (FOREIGN_DICT would win over them).
"""
import collections
import hashlib
import json
import os
import unicodedata

from .llm import extract_json, json_strings
from .sources import words_of

HERE = os.path.dirname(os.path.abspath(__file__))
RESOURCES = os.path.join(HERE, 'resources')


def resource_lines(name):
    with open(os.path.join(RESOURCES, name), encoding='utf-8') as f:
        return [line.strip() for line in f if line.strip() and not line.startswith('#')]


# ---------------------------------------------------------------- profile

PROFILE_PROMPT = """You are a linguist preparing data for a word-level language classifier of {name} (ISO 639-1: {code}).
Answer with ONE JSON object, no prose:
{{
 "name": "{name}",
 "alphabet": "every lowercase letter used in native {name} words, as one string",
 "scripts": ["Unicode script names, e.g. LATIN"],
 "neighbours": ["ISO 639-1 codes of up to 6 languages a {name} text is most easily confused with or mixed with"],
 "morphology": "isolating | fusional | agglutinative | polysynthetic",
 "suffixes": ["up to 150 frequent inflectional and derivational endings, without hyphen, all vowel-harmony variants"],
 "prefixes": ["frequent prefixes, may be empty"],
 "function_words": ["150 closed-class words: articles, pronouns, conjunctions, postpositions/prepositions, particles, auxiliaries"],
 "rules": ["up to 12 short, checkable statements about the spelling and word structure of {name} that distinguish it from its neighbours"],
 "vowel_harmony": {{"front": "letters", "back": "letters", "neutral": "letters"}} or null
}}"""


def profile(llm, name, code, train_words):
    """The model's description of the language, checked against the corpus (letters, function words)."""
    raw = llm.ask(PROFILE_PROMPT.format(name=name, code=code), 'profile', max_tokens=6000) if llm else ''
    p = extract_json(raw, '{') or {}
    if not isinstance(p, dict):
        p = {}
    letters = collections.Counter(ch for w in train_words for ch in w if ch.isalpha())
    total = sum(letters.values()) or 1
    corpus_alpha = ''.join(sorted(ch for ch, n in letters.items() if n / total >= 2e-4))
    p.setdefault('name', name)
    p['code'] = code
    p['alphabet_model'] = p.get('alphabet', '')
    # the corpus decides: a letter the model forgot but the corpus uses is kept, a letter the corpus never uses is not
    p['alphabet'] = ''.join(sorted(set(corpus_alpha) | (set(p.get('alphabet', '')) & set(letters))))
    p['alphabet_corpus_only'] = ''.join(sorted(set(corpus_alpha) - set(p.get('alphabet_model', ''))))
    p.setdefault('neighbours', [])
    p.setdefault('suffixes', [])
    p.setdefault('function_words', [])
    p.setdefault('rules', [])
    p['from_model'] = bool(raw)
    return p


def in_alphabet(word, alphabet):
    return all(ch in alphabet for ch in word)


def nfc(w):
    return unicodedata.normalize('NFC', w.strip().lower())


# ---------------------------------------------------------------- categories

CATEGORY_PROMPT = """Write {n} common {name} words for each of these topics. Native {name} words only: no English, no
international words that {name} writes like English, no proper names, no phrases with spaces, lowercase, dictionary
form and also frequent inflected forms. Answer with ONE JSON object {{"topic": ["word", ...], ...}} and nothing else.
Topics: {topics}"""


def categories_llm(llm, name, topics, per_topic=80, batch=4):
    """A few topics per call (an answer cut at the token limit is not JSON: 16 topics x 80 Hungarian words were);
    topics missing from an answer are asked once more, alone."""
    out = {}

    def ask(part, purpose):
        raw = llm.ask(CATEGORY_PROMPT.format(n=per_topic, name=name, topics=', '.join(part)), purpose,
                      max_tokens=8000, temperature=0.5)
        data = extract_json(raw)
        data = data if isinstance(data, dict) else {}
        for t in part:
            words = data.get(t) or []
            if words:
                out[t] = [w for w in words if isinstance(w, str)]

    for i in range(0, len(topics), batch):
        ask(topics[i:i + batch], 'categories:%d' % (i // batch))
    for t in topics:
        if t not in out:
            ask([t], 'categories-retry:%s' % t)
            out.setdefault(t, [])
    return out


def categories_buckets(freq_words, n_buckets=128, per_bucket=150, skip_top=200):
    """Without a model: frequent corpus words in buckets by hash. The detectors model letter patterns, not meaning,
    so a bucket of ~150 frequent words is a category for them."""
    pool = [w for w in freq_words[skip_top:skip_top + n_buckets * per_bucket * 2]]
    out = collections.defaultdict(list)
    for w in pool:
        b = int(hashlib.sha256(w.encode('utf-8')).hexdigest()[:8], 16) % n_buckets
        if len(out['bucket-%03d' % b]) < per_bucket:
            out['bucket-%03d' % b].append(w)
    return dict(sorted(out.items()))


def clean_categories(cats, alphabet, attested, foreign):
    """Lowercase, NFC, one word, letters of the alphabet, at least 2 letters; a word of the foreign lists stays only
    when the corpus attests it. Returns the clean dataset and per-category statistics."""
    clean, stats = {}, {}
    for cat, words in cats.items():
        seen, kept = set(), []
        dropped = collections.Counter()
        for w in words:
            w = nfc(w)
            if not w or ' ' in w or len(w) < 2:
                dropped['shape'] += 1
            elif not in_alphabet(w, alphabet):
                dropped['alphabet'] += 1
            elif w in foreign and w not in attested:
                dropped['foreign'] += 1
            elif w in seen:
                dropped['duplicate'] += 1
            else:
                seen.add(w)
                kept.append(w)
        if len(kept) >= 10:
            clean[cat] = kept
        stats[cat] = {'given': len(words), 'kept': len(kept), 'attested': sum(w in attested for w in kept),
                      'dropped': dict(dropped)}
    return clean, stats


# ---------------------------------------------------------------- lists

def function_words(profile_words, train_counts, alphabet, top_fallback=60):
    attested = [nfc(w) for w in profile_words if nfc(w) in train_counts and in_alphabet(nfc(w), alphabet)]
    if len(attested) >= 20:
        return sorted(set(attested))
    return sorted(w for w, _ in train_counts.most_common(top_fallback * 3) if len(w) <= 4)[:top_fallback]


def dictionary(train_counts, freq, alphabet, foreign_rank, size, min_count=2):
    """Corpus words (TRAIN, count >= min_count) and the frequency list, most frequent first, up to `size`. A word
    ranked much higher in a foreign list than in the language's own lists is left out: subtitle lists and
    encyclopedia text (titles, quotations) carry English — "the", "of", "in" were in the first Hungarian dictionary
    and English text read 32% native. A word as frequent at home as abroad stays (Hungarian "is", "a")."""
    own_rank = {}
    for i, (w, _) in enumerate(freq):
        own_rank.setdefault(w, i)
    for i, (w, _) in enumerate(train_counts.most_common()):
        own_rank[w] = min(own_rank.get(w, i), i)
    ranked = [w for w, _ in freq] + [w for w, n in train_counts.most_common() if n >= min_count]
    out, seen = [], set()
    for w in ranked:
        if w in seen or len(w) < 2 or not in_alphabet(w, alphabet):
            continue
        seen.add(w)
        fr = foreign_rank.get(w)
        if fr is not None and own_rank.get(w, 10 ** 9) > 3 * fr + 50:
            continue
        out.append(w)
        if len(out) >= size:
            break
    return out


def foreign_lists(lists, own, per_language):
    """{word: [langs]} of the other languages' top `per_language` words, minus the language's own words."""
    out = collections.defaultdict(list)
    for lang, words in sorted(lists.items()):
        for w in words[:per_language]:
            if w not in own and len(w) >= 2:
                out[w].append(lang)
    return out


def foreign_rank(lists, top=5000):
    rank = {}
    for words in lists.values():
        for i, w in enumerate(words[:top]):
            rank[w] = min(rank.get(w, 10 ** 9), i)
    return rank


def suffix_support(suffixes, vocabulary, min_stem=3):
    """For each ending: how many corpus words are a corpus word plus this ending (the ending is real when many are).
    Returns {suffix: distinct stems}."""
    vocab = set(vocabulary)
    out = {}
    for s in sorted(set(nfc(x).lstrip('-') for x in suffixes if x)):
        if not s:
            continue
        n = 0
        for w in vocab:
            if len(w) - len(s) >= min_stem and w.endswith(s) and w[:-len(s)] in vocab:
                n += 1
        out[s] = n
    return out


def discover_suffixes(vocabulary, min_stem=3, max_len=5, top=120, min_support=20):
    """Endings found in the corpus alone: an ending that turns many corpus words into other corpus words."""
    vocab = set(vocabulary)
    counts = collections.Counter()
    for w in vocab:
        for k in range(1, max_len + 1):
            if len(w) - k >= min_stem and w[:-k] in vocab:
                counts[w[-k:]] += 1
    return {s: n for s, n in counts.most_common(top) if n >= min_support}


INJECTION_PROMPT = """Translate each English sentence into natural {name}, the way a person would type it into a chat
or an e-mail. Give two different wordings for each. Answer with ONE JSON list of strings and nothing else.
Sentences: {sentences}"""


def injection_phrases(llm, name, sentences, answers=None):
    """The translations, from any shape of answer (Gemini 4 Carbon's Danish answer was not a plain list and became 0
    phrases, unnoticed): asked once more when fewer than one per sentence came out. `answers` collects the raw texts."""
    if not llm:
        return []
    prompt = INJECTION_PROMPT.format(name=name, sentences=json.dumps(sentences, ensure_ascii=False))
    source = set(' '.join(words_of(s)) for s in sentences)
    best = []
    for _ in range(2):
        raw = llm.ask(prompt, 'injections', max_tokens=6000) or ''
        if answers is not None:
            answers.append(raw)
        got = [' '.join(s.split()) for s in json_strings(raw)]
        # the English source may be echoed beside its translation; a single word is a label ("Danish")
        got = [s for s in dict.fromkeys(got) if len(words_of(s)) > 1 and ' '.join(words_of(s)) not in source]
        best = max(best, got, key=len)
        if len(best) >= len(sentences):
            break
    return best


def phrase_windows(sentences, n=3):
    """`n`-word windows of each sentence, lowercase: the phrase step matches whole words, so a window survives a
    different start or end of the sentence."""
    out = set()
    for s in sentences:
        ws = words_of(s)
        for i in range(0, max(1, len(ws) - n + 1)):
            if len(ws) >= n:
                out.add(' '.join(ws[i:i + n]))
    return sorted(out)


# ---------------------------------------------------------------- writing

def write_language(dirpath, categories, function, dictionary_words, foreign, brands, phrases, suffixes):
    os.makedirs(os.path.join(dirpath, 'words'), exist_ok=True)
    for f in os.listdir(os.path.join(dirpath, 'words')):
        os.remove(os.path.join(dirpath, 'words', f))
    index = os.path.join(dirpath, 'categories.txt')
    if os.path.exists(index):
        os.remove(index)
    for cat, words in categories.items():
        _write(os.path.join(dirpath, 'words', cat + '.csv'), ['%s,' % w for w in words])
    _write(os.path.join(dirpath, 'function_words.txt'), function)
    _write(os.path.join(dirpath, 'dictionary.txt'), dictionary_words)
    _write(os.path.join(dirpath, 'foreign_words.txt'), ['%s\t%s' % (w, ','.join(ls)) for w, ls in sorted(foreign.items())])
    _write(os.path.join(dirpath, 'brands.txt'), brands)
    _write_or_remove(os.path.join(dirpath, 'injection_phrases.txt'), phrases)
    _write_or_remove(os.path.join(dirpath, 'suffixes.txt'), suffixes)
    # last: its presence means the directory is complete (an interrupted build is written again)
    _write(index, sorted(categories))


def _write(path, lines):
    with open(path + '.tmp', 'w', encoding='utf-8', newline='\n') as f:
        f.write('\n'.join(lines) + '\n')
    os.replace(path + '.tmp', path)


def _write_or_remove(path, lines):
    if lines:
        _write(path, lines)
    elif os.path.exists(path):
        os.remove(path)
