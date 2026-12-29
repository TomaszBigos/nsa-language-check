"""Material for a language: article text from a Wikipedia dump (streamed and cut after N characters, no full
download), frequency lists (hermitdave/FrequencyWords, OpenSubtitles 2018, CC BY-SA 4.0), and the split of the text
into TRAIN (word lists are built from it) and HOLDOUT (the gates measure on it) by a hash of each paragraph —
a list must never be built from the text it is measured on (measured in the source project: ~3x too good).
"""
import bz2
import codecs
import collections
import hashlib
import html
import os
import re
import shutil
import subprocess
import time
import unicodedata
import urllib.error
import urllib.request

from .llm import NETWORK_WAIT, no_network

WIKI_URL = 'https://dumps.wikimedia.org/{l}wiki/latest/{l}wiki-latest-pages-articles.xml.bz2'
FREQ_URL = 'https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/{l}/{l}_50k.txt'
USER_AGENT = 'nsa-language-agent/0.1 (research; language classifier data)'


class _CurlStream:
    """Fallback when Python's certificate store rejects a site (seen on Windows): curl uses the system store."""

    def __init__(self, url):
        self.p = subprocess.Popen(['curl', '-sSL', '-A', USER_AGENT, url], stdout=subprocess.PIPE)

    def read(self, n=-1):
        return self.p.stdout.read(n) if n >= 0 else self.p.stdout.read()

    def __enter__(self):
        return self

    def __exit__(self, *a):
        self.p.kill()
        self.p.wait()


def open_url(url, timeout=120):
    req = urllib.request.Request(url, headers={'User-Agent': USER_AGENT})
    t0 = time.time()
    while True:
        try:
            return urllib.request.urlopen(req, timeout=timeout)
        except urllib.error.URLError as e:
            if no_network(e) and time.time() - t0 < NETWORK_WAIT:
                time.sleep(30)  # the network is down: wait for it instead of stopping the run
                continue
            if 'CERTIFICATE' not in str(e).upper() or not shutil.which('curl'):
                raise
            return _CurlStream(url)


def clean_wikitext(t):
    t = re.sub(r'<ref[^>]*/>', '', t)
    t = re.sub(r'<ref.*?</ref>', '', t, flags=re.S)
    for _ in range(3):
        t = re.sub(r'\{\{[^{}]*\}\}', '', t)
    t = re.sub(r'\{\|.*?\|\}', '', t, flags=re.S)
    t = re.sub(r'\[\[(?:[^|\]]*\|)?([^\]]*)\]\]', r'\1', t)
    t = re.sub(r'\[https?://\S+ ?([^\]]*)\]', r'\1', t)
    t = re.sub(r"'{2,}", '', t)
    t = re.sub(r'<[^>]+>', '', t)
    t = re.sub(r'^[=*#:;|!].*$', '', t, flags=re.M)
    return html.unescape(t)


def fetch_wiki(lang, out_path, max_chars=3_000_000, min_par=200):
    """Paragraphs of articles (namespace 0, no redirects), one per line, until `max_chars`."""
    if os.path.exists(out_path) and os.path.getsize(out_path) > 0:
        return out_path
    dec = bz2.BZ2Decompressor()
    # a character may be cut between two chunks: the decoder keeps its first bytes for the next one
    utf8 = codecs.getincrementaldecoder('utf-8')('replace')
    buf, total, pars = '', 0, []
    page_re = re.compile(r'<page>(.*?)</page>', re.S)
    with open_url(WIKI_URL.format(l=lang)) as r:
        while total < max_chars:
            chunk = r.read(1 << 16)
            if not chunk:
                break
            buf += utf8.decode(dec.decompress(chunk))
            last = 0
            for m in page_re.finditer(buf):
                last = m.end()
                page = m.group(1)
                if '<ns>0</ns>' not in page or '<redirect' in page:
                    continue
                tm = re.search(r'<text[^>]*>(.*?)</text>', page, re.S)
                if not tm:
                    continue
                for p in clean_wikitext(html.unescape(tm.group(1))).split('\n'):
                    p = ' '.join(p.split())
                    if len(p) >= min_par:
                        pars.append(p)
                        total += len(p)
            buf = buf[last:]
    if not pars:  # an empty file would count as fetched on every later run
        raise RuntimeError('no article text in the %s Wikipedia dump' % lang)
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with open(out_path + '.tmp', 'w', encoding='utf-8') as f:
        f.write('\n'.join(pars) + '\n')
    os.replace(out_path + '.tmp', out_path)
    return out_path


def fetch_freq(lang, out_path, local_dir=None):
    """`<lang>_50k.txt` (word count per line): from `local_dir` when it is there, else downloaded."""
    if os.path.exists(out_path) and os.path.getsize(out_path) > 0:
        return out_path
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    if local_dir and os.path.exists(os.path.join(local_dir, '%s_50k.txt' % lang)):
        shutil.copyfile(os.path.join(local_dir, '%s_50k.txt' % lang), out_path)
        return out_path
    with open_url(FREQ_URL.format(l=lang)) as r, open(out_path + '.tmp', 'wb') as f:
        f.write(r.read())
    os.replace(out_path + '.tmp', out_path)
    return out_path


def read_freq(path, limit=None):
    """[(word, count)] in the file's order (most frequent first)."""
    out = []
    with open(path, encoding='utf-8', errors='replace') as f:
        for line in f:
            parts = line.split()
            if len(parts) == 2 and parts[1].isdigit():
                out.append((parts[0].lower(), int(parts[1])))
                if limit and len(out) >= limit:
                    break
    return out


def is_holdout(paragraph, share=10):
    """Every `share`-th paragraph by content hash (stable across runs and machines)."""
    return int(hashlib.sha256(paragraph.encode('utf-8')).hexdigest()[:8], 16) % share == 0


def split(paragraphs, share=10):
    train, holdout = [], []
    for p in paragraphs:
        (holdout if is_holdout(p, share) else train).append(p)
    return train, holdout


def read_lines(path):
    with open(path, encoding='utf-8') as f:
        return [line.rstrip('\n') for line in f if line.strip()]


def scripts_of(paragraphs, limit=20000):
    """{script: share of the letters} of a text, by the first word of the Unicode character name."""
    counts = collections.Counter()
    for p in paragraphs:
        counts.update(unicodedata.name(ch, '?').split()[0].split('-')[0] for ch in p if ch.isalpha())
        if sum(counts.values()) >= limit:
            break
    total = sum(counts.values()) or 1
    return {k: n / total for k, n in counts.items()}


def same_script(target, neighbour, major=0.1):
    """Whether at least half of the neighbour's letters are in a script the target text really uses."""
    main = {k for k, v in scripts_of(target).items() if v >= major}
    return sum(v for k, v in scripts_of(neighbour).items() if k in main) >= 0.5


# The library's token (Tokenizer.TOKEN_REGEX): letters and digits with at least one letter; an apostrophe or a hyphen
# ends a word ("l'homme" -> "l", "homme"). A list word the tokenizer can never produce would be dead weight.
WORD_RE = re.compile(r"[^\W_]*[^\W\d_][^\W_]*", re.U)


def words_of(text):
    return [w.lower() for w in WORD_RE.findall(text)]
