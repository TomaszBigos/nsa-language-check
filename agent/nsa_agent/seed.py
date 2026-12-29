"""Starting a run from another run's inputs, so that runs differ only in what is being compared (e.g. the model).

- material: the corpus, the frequency lists and the neighbours' text (no model answers) — the same text, the same
  TRAIN/HOLDOUT split, no second download;
- categories: the model's raw category words — runs that compare the reasoning steps share the bulk word lists;
- tests: the test documents (`manifest.tsv` + texts, paths rewritten) — every run measured on the same documents,
  attacks included, so no run is tested on its own model's translations;
- neighbours: fixed in `answers.json`, so every run's gates measure the same languages.

Nothing is overwritten: a file the run already has stays (a resumed run keeps its own state).
"""
import glob
import hashlib
import json
import os
import shutil

SHARED = 'SHARED.txt'  # in tests/: the documents came from outside, a reset must not rebuild them


def _copy(src, dst):
    if os.path.exists(dst):
        return False
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    shutil.copyfile(src, dst)
    return True


def material_from(src_run, run_dir):
    n = 0
    m_src, m_dst = os.path.join(src_run, 'material'), os.path.join(run_dir, 'material')
    for pat in ('wiki_*.txt', 'freq_*.txt', 'nb_*.txt', os.path.join('lists', '*')):
        for f in glob.glob(os.path.join(m_src, pat)):
            n += _copy(f, os.path.join(m_dst, os.path.relpath(f, m_src)))
    if not glob.glob(os.path.join(m_src, 'wiki_*.txt')):
        raise FileNotFoundError('no corpus in %s' % m_src)
    return n


def categories_from(src_run, run_dir):
    for name in ('categories_raw_model.json', 'categories_model.json'):
        f = os.path.join(src_run, 'material', name)
        if os.path.exists(f):
            _copy(f, os.path.join(run_dir, 'material', 'categories_raw_model.json'))
            return name
    raise FileNotFoundError('no model categories in %s' % src_run)


def tests_from(src_tests, run_dir):
    """Copies a test set (a directory with manifest.tsv); paths inside it point to the copy."""
    src_tests = os.path.abspath(src_tests)
    dst = os.path.join(run_dir, 'tests')
    marker = os.path.join(dst, SHARED)
    if os.path.exists(os.path.join(dst, 'manifest.tsv')):
        if _contents(dst) != _contents(src_tests):
            raise FileExistsError('%s holds another test set than %s: the run would not be measured on the shared one; '
                                  'use a new run directory' % (dst, src_tests))
        _mark(marker, src_tests)
        return 0
    os.makedirs(dst, exist_ok=True)
    rows = []
    with open(os.path.join(src_tests, 'manifest.tsv'), encoding='utf-8') as f:
        for line in f:
            if not line.strip():
                continue
            doc_id, path = line.rstrip('\n').split('\t', 1)
            if os.path.normcase(os.path.dirname(os.path.abspath(path))) == os.path.normcase(src_tests):
                new = os.path.join(dst, os.path.basename(path))
                shutil.copyfile(path, new)
                path = os.path.abspath(new)
            rows.append('%s\t%s' % (doc_id, path))
    with open(os.path.join(dst, 'manifest.tsv'), 'w', encoding='utf-8', newline='\n') as f:
        f.write('\n'.join(rows) + '\n')
    _mark(marker, src_tests)
    return len(rows)


def _mark(path, src):
    with open(path, 'w', encoding='utf-8') as f:
        f.write(src + '\n')


def _contents(tests):
    """{document id: hash of its text} of a test set (None for a missing document)."""
    out = {}
    with open(os.path.join(tests, 'manifest.tsv'), encoding='utf-8') as f:
        for line in f:
            if line.strip():
                doc_id, path = line.rstrip('\n').split('\t', 1)
                out[doc_id] = None
                if os.path.exists(path):
                    with open(path, 'rb') as d:
                        out[doc_id] = hashlib.sha256(d.read()).digest()
    return out


def answer(run_dir, key, value):
    os.makedirs(run_dir, exist_ok=True)
    path = os.path.join(run_dir, 'answers.json')
    ans = {}
    if os.path.exists(path):
        with open(path, encoding='utf-8') as f:
            ans = json.load(f)
    ans[key] = value
    with open(path, 'w', encoding='utf-8') as f:
        json.dump(ans, f, ensure_ascii=False, indent=1)
