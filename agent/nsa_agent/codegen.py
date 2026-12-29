"""The engineer: a model writes a word step for this language (a `WordStageProvider`), the agent checks the source,
compiles it against the library, packs it as a plugin jar and hands it to the evaluator.

The engine and the built-in steps are never changed: the generated class only reads the language's data. Its source
is refused before compiling when it reaches for files, network, processes, threads, reflection or class loading — the
agent runs it on the user's machine.
"""
import glob
import os
import re
import subprocess
import zipfile

from .evaluate import LIB, classpath, java_exe
from .java_source import blank_comments, decode_escapes
from .llm import extract_json

FORBIDDEN = ['java.io', 'java.nio', 'java.net', 'Runtime', 'ProcessBuilder', 'System.exit', 'Thread', 'reflect',
             'ClassLoader', 'Unsafe', 'System.getenv', 'System.setProperty', 'native ', 'ServiceLoader',
             # reflection without naming its package, and the parts of java.util that touch files
             'forName', 'getClass', 'getMethod', 'getMethods', 'getDeclaredMethod', 'getDeclaredMethods',
             'getConstructor', 'getConstructors', 'getDeclaredConstructor', 'getDeclaredConstructors', 'newInstance',
             'invoke', 'Process', 'System.load', 'System.loadLibrary', 'Formatter', 'java.util.zip', 'java.util.jar',
             'java.util.logging', 'java.util.prefs', 'javax.', 'jdk.', 'sun.']
API_FILES = ['WordStage.java', 'WordStageProvider.java', 'LanguageData.java', 'model/Verdict.java']

PROMPT = """You extend a word classifier for {name} with ONE Java class: a word step that decides words the
built-in steps leave to the detectors, using a rule of {name} spelling or word structure.

The API (package org.madatalk.language):
{api}

Facts about {name} (from a model, partly checked on a corpus):
{rules}

Corpus measurements:
{measured}

Earlier attempts and what the gates measured (do not repeat an idea that was not kept):
{previous}

Errors of the current pipeline (word, verdict, deciding step):
- words of {name} text that are NOT recognised as native:
{misses}
- words of neighbouring languages that pass as native:
{false_natives}

Write the class `{cls}` in package `org.madatalk.agentstage`, implementing `WordStageProvider` with name() = "{stage}".
Rules: return null when unsure (the detectors decide); NATIVE only with strong evidence; FOREIGN only for spelling
{name} never has; use only java.lang and java.util; no I/O except `data.lines(...)` (do not call it here: no extra
files exist); no static mutable state; it must be fast (called for every unknown word); case: words arrive lowercase.
Answer with one line `IDEA: <one sentence>` and then the complete source file in one ```java code block."""

FIX_PROMPT = """The class `{cls}` (package org.madatalk.agentstage, implements WordStageProvider, name() = "{stage}") did
not compile or was refused. Fix it using ONLY the API below — its types and constants are exactly these, do not guess
others. Answer with `IDEA: ...` and one ```java block.

The API (package org.madatalk.language):
{api}

Problem:
{error}
Source:
{source}"""


def api_text():
    base = os.path.join(LIB, 'nsa-language', 'src', 'main', 'java', 'org', 'madatalk', 'language')
    parts = []
    for f in API_FILES:
        src = open(os.path.join(base, f), encoding='utf-8').read()
        src = re.sub(r'/\*\*.*?\*/', '', src, flags=re.S)
        parts.append(re.sub(r'\n\s*\n', '\n', src).strip())
    return '\n\n'.join(parts)


def code_only(src):
    """The source without comments, string and char literals: a comment about "native words" is not the `native`
    keyword (first French run: a step refused for its comment, and the model, not told why, spent four fixes)."""
    # escapes first, as javac does; spaces around a dot are legal Java and must not hide a name
    return re.sub(r'\s*\.\s*', '.', blank_comments(decode_escapes(src), literals=True))


def check_source(src, cls):
    code = code_only(src)
    bad = [t.strip() for t in FORBIDDEN
           if re.search(r'(?<!\w)' + re.escape(t.strip()) + (r'\b' if t.strip()[-1].isalnum() else ''), code)]
    if bad:
        return 'forbidden in code (comments and strings do not count): ' + ', '.join(bad) + \
               ' — use only java.lang and java.util, no I/O, threads, reflection, processes or the `native` keyword'
    if 'package org.madatalk.agentstage;' not in src or ('class ' + cls) not in src:
        return 'the class must be org.madatalk.agentstage.' + cls
    return None


def compile_plugin(src, cls, work):
    """javac + jar with the ServiceLoader entry; returns (jar path, error)."""
    srcdir = os.path.join(work, 'src', 'org', 'madatalk', 'agentstage')
    out = os.path.join(work, 'classes')
    os.makedirs(srcdir, exist_ok=True)
    os.makedirs(out, exist_ok=True)
    path = os.path.join(srcdir, cls + '.java')
    with open(path, 'w', encoding='utf-8', newline='\n') as f:
        f.write(src)
    javac = os.path.join(os.path.dirname(java_exe()), 'javac.exe' if os.name == 'nt' else 'javac') \
        if os.path.dirname(java_exe()) else 'javac'
    p = subprocess.run([javac, '-encoding', 'UTF-8', '-cp', classpath(), '-d', out, path],
                       capture_output=True, text=True, encoding='utf-8', errors='replace')
    if p.returncode != 0:
        return None, (p.stderr or p.stdout)[-2500:]
    jar = os.path.join(work, cls + '.jar')
    with zipfile.ZipFile(jar, 'w', zipfile.ZIP_DEFLATED) as z:
        for f in glob.glob(os.path.join(out, '**', '*.class'), recursive=True):
            z.write(f, os.path.relpath(f, out).replace(os.sep, '/'))
        z.writestr('META-INF/services/org.madatalk.language.WordStageProvider', 'org.madatalk.agentstage.%s\n' % cls)
    return jar, None


def parse_answer(text):
    """`IDEA: ...` and the last ```java block (a JSON object with "java" is accepted too)."""
    blocks = re.findall(r"```(?:java)?\s*\n(.*?)```", text or '', re.S)
    idea = re.search(r'IDEA:\s*(.+)', text or '')
    if blocks:
        return {'idea': idea.group(1).strip() if idea else '', 'java': blocks[-1]}
    j = extract_json(text or '')
    return j if isinstance(j, dict) else {}


def write_stage(llm, name, rules, measured, misses, false_natives, work, attempt, previous=(), max_fixes=3):
    """Asks for a step, fixes compile errors with the model; returns dict(stage, idea, jar, source, tries) or None.
    Every raw answer is kept next to the source (answer_N.txt)."""
    cls = 'AgentStage%d' % attempt
    stage = 'agent-%d' % attempt
    os.makedirs(os.path.join(work, cls), exist_ok=True)
    prompt = PROMPT.format(name=name, api=api_text(), rules='\n'.join('- ' + r for r in rules) or '- (none)',
                           measured=measured, misses='\n'.join(misses[:60]) or '(none)',
                           false_natives='\n'.join(false_natives[:60]) or '(none)', cls=cls, stage=stage,
                           previous='\n'.join('- %s: %s -> %s' % (p.get('stage'), p.get('idea', ''), p.get('outcome', ''))
                                              for p in previous) or '(none)')

    def ask(text, purpose, temperature, tries):
        raw = llm.ask(text, purpose, max_tokens=8000, temperature=temperature)
        with open(os.path.join(work, cls, 'answer_%d.txt' % tries), 'w', encoding='utf-8') as f:
            f.write(raw or '')
        return parse_answer(raw)

    answer = ask(prompt, 'codegen:%d' % attempt, 0.6, 0)
    tries = 0
    while True:
        src = answer.get('java', '')
        tries += 1
        err = check_source(src, cls) if src else 'no source in the answer'
        jar = None
        if not err:
            jar, err = compile_plugin(src, cls, os.path.join(work, cls))
        if jar:
            return {'stage': stage, 'idea': answer.get('idea', ''), 'jar': jar, 'source': src, 'tries': tries}
        if tries > max_fixes:
            return {'stage': stage, 'idea': answer.get('idea', ''), 'jar': None, 'source': src, 'tries': tries,
                    'error': err}
        answer = ask(FIX_PROMPT.format(cls=cls, stage=stage, api=api_text(), error=err, source=src or '(none)'),
                     'codegen-fix:%d' % attempt, 0.2, tries)
