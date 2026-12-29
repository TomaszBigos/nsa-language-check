"""The language model behind the agent: an OpenAI-compatible chat endpoint (OpenRouter by default), a ledger of
every call with its tokens and cost, and a hard budget checked BEFORE each call against the worst case.

The agent works without a model too (`FakeLLM` in the tests, `--offline` in the CLI): every step that asks a model
has a fallback that uses only the downloaded material, so the model improves the result, it does not make it.
"""
import datetime
import http.client
import json
import os
import re
import time
import urllib.error
import urllib.request


class BudgetExceeded(RuntimeError):
    pass


class Ledger:
    """Append-only JSONL of calls. `limit_usd` caps this run; `shared` (optional) is a ledger of other tools whose
    total also counts against `shared_limit_usd` (e.g. the ledger of the research repository's collector)."""

    def __init__(self, path, limit_usd, shared=None, shared_limit_usd=None):
        self.path, self.limit = path, limit_usd
        self.shared, self.shared_limit = shared, shared_limit_usd

    @staticmethod
    def total(path):
        if not path or not os.path.exists(path):
            return 0.0
        s = 0.0
        with open(path, encoding='utf-8') as f:
            for line in f:
                if line.strip():
                    s += json.loads(line).get('costUsd') or 0.0
        return s

    def spent(self):
        return self.total(self.path)

    def check(self, worst_case):
        if self.spent() + worst_case > self.limit:
            raise BudgetExceeded('run budget $%.2f: spent $%.4f, next call up to $%.4f'
                                 % (self.limit, self.spent(), worst_case))
        if self.shared and self.shared_limit is not None and self.total(self.shared) + worst_case > self.shared_limit:
            raise BudgetExceeded('shared budget $%.2f reached (%s)' % (self.shared_limit, self.shared))

    def record(self, entry):
        line = json.dumps(entry, ensure_ascii=False) + '\n'
        for p in filter(None, (self.path, self.shared)):
            os.makedirs(os.path.dirname(os.path.abspath(p)), exist_ok=True)
            with open(p, 'a', encoding='utf-8') as f:
                f.write(line)

    def tokens(self):
        """(calls, prompt tokens, completion tokens, cost) of this run."""
        calls = pt = ct = 0
        cost = 0.0
        if os.path.exists(self.path):
            with open(self.path, encoding='utf-8') as f:
                for line in f:
                    if line.strip():
                        e = json.loads(line)
                        calls += 1
                        pt += e.get('promptTokens') or 0
                        ct += e.get('completionTokens') or 0
                        cost += e.get('costUsd') or 0.0
        return calls, pt, ct, cost


NETWORK_WAIT = 1800  # seconds a call waits for the network to come back before the run stops


def no_network(e):
    """True for an error raised before the request reached the server (name resolution, refused or unreachable
    connection) — not for an HTTP error or a timeout of a request that may have been processed."""
    if getattr(e, 'code', None) is not None:
        return False
    reason = getattr(e, 'reason', e)
    if isinstance(reason, (ConnectionRefusedError, ConnectionResetError)):
        return True
    text = str(reason).lower()
    return any(s in text for s in ('getaddrinfo', 'name or service not known', 'nodename nor servname',
                                   'network is unreachable', 'no route to host', 'errno 11001', 'errno 10065',
                                   'errno 10051'))


NO_REASONING = {'enabled': False}
LOW_REASONING = {'effort': 'low'}   # some models cannot turn reasoning off ("Reasoning is mandatory")
REASONING_ROOM = 4000               # tokens added to max_tokens for it


def reasoning_mandatory(e):
    """A 400 from a model whose reasoning cannot be disabled (the body is read once and kept on the error)."""
    try:
        body = e.read().decode('utf-8', 'replace')
    except Exception:
        body = ''
    return 'reasoning is mandatory' in body.lower()


class OpenRouterLLM:
    """Chat completions over HTTPS. Prices come from the provider's model list (per token)."""

    def __init__(self, model, key, ledger, base='https://openrouter.ai/api/v1', label='language-agent',
                 reasoning=NO_REASONING):
        self.model, self.key, self.ledger, self.base, self.label = model, key, ledger, base, label
        self.price_in, self.price_out = self._prices()
        self.reasoning = reasoning  # a comparison gives every model the same (LOW_REASONING)

    def _get(self, url):
        with urllib.request.urlopen(urllib.request.Request(url), timeout=60) as r:
            return json.load(r)

    def _prices(self):
        for m in self._get(self.base + '/models')['data']:
            if m['id'] == self.model:
                p = m.get('pricing', {})
                return float(p.get('prompt', 0)), float(p.get('completion', 0))
        raise ValueError('model not in the provider list: ' + self.model)

    def ask(self, prompt, purpose, max_tokens=4000, temperature=0.3, system=None):
        worst = 2.0 * (len(prompt) / 2 * self.price_in + max_tokens * self.price_out)
        self.ledger.check(worst)
        messages = ([{'role': 'system', 'content': system}] if system else []) + [{'role': 'user', 'content': prompt}]

        def request():
            # reasoning off where the model allows it; a model that cannot turn it off gets the lowest effort and
            # room for it on top of the answer (reasoning tokens count against max_tokens)
            body = {'model': self.model, 'messages': messages, 'temperature': temperature, 'usage': {'include': True},
                    'reasoning': self.reasoning,
                    'max_tokens': max_tokens + (REASONING_ROOM if self.reasoning != NO_REASONING else 0)}
            return urllib.request.Request(self.base + '/chat/completions', data=json.dumps(body).encode('utf-8'),
                                          headers={'Authorization': 'Bearer ' + self.key,
                                                   'Content-Type': 'application/json'})
        req = request()
        t0 = time.time()
        last = None
        attempt = 0
        while attempt < 3:
            try:
                with urllib.request.urlopen(req, timeout=300) as r:
                    data = json.load(r)
                if not data.get('choices'):  # HTTP 200 with the provider's error in the body
                    raise ValueError('no answer: %s' % json.dumps(data.get('error') or data)[:300])
                break
            except (OSError, http.client.HTTPException, ValueError) as e:
                # URLError and TimeoutError are OSErrors; so is a connection cut while the answer is being read
                last = e
                code = getattr(e, 'code', None)
                if code == 400 and self.reasoning == NO_REASONING and reasoning_mandatory(e):
                    self.reasoning = LOW_REASONING  # for every later call of this model too
                    worst = 2.0 * (len(prompt) / 2 * self.price_in + (max_tokens + REASONING_ROOM) * self.price_out)
                    self.ledger.check(worst)
                    req = request()
                    continue
                if code in (400, 401, 402, 403, 404):
                    raise
                if isinstance(e, urllib.error.URLError) and no_network(e) and time.time() - t0 < NETWORK_WAIT:
                    # the request never left the machine (a run stopped on a DNS failure): wait for the network,
                    # without spending the attempts meant for the provider's own errors
                    time.sleep(30)
                    continue
                attempt += 1
                time.sleep(20 * attempt)
        else:
            # the generation may have happened: charge the worst case
            self.ledger.record(self._entry(purpose, 0, 0, worst, time.time() - t0, error=str(last)))
            raise RuntimeError('model call failed: %s' % last)
        usage = data.get('usage') or {}
        text = data['choices'][0]['message'].get('content') or ''
        pt, ct = usage.get('prompt_tokens', 0), usage.get('completion_tokens', 0)
        cost = usage.get('cost')
        if cost is None:
            cost = pt * self.price_in + ct * self.price_out
        self.ledger.record(self._entry(purpose, pt, ct, cost, time.time() - t0,
                                       finish=data['choices'][0].get('finish_reason'),
                                       reasoning=(usage.get('completion_tokens_details') or {}).get('reasoning_tokens')
                                       if self.reasoning != NO_REASONING else None))
        return text

    def _entry(self, purpose, pt, ct, cost, seconds, **extra):
        e = {'label': self.label, 'purpose': purpose, 'requestedModel': self.model, 'promptTokens': pt,
             'completionTokens': ct, 'costUsd': cost, 'durationMs': int(seconds * 1000),
             'createdAt': datetime.datetime.now(datetime.timezone.utc).isoformat(), 'collector': 'nsa-agent'}
        e.update(extra)
        return e


class FakeLLM:
    """Canned answers by purpose (tests and offline runs). An unknown purpose answers '' — the caller's fallback."""

    def __init__(self, answers=None, ledger=None):
        self.answers, self.ledger, self.calls = answers or {}, ledger, []

    def ask(self, prompt, purpose, **_):
        self.calls.append(purpose)
        a = self.answers.get(purpose, self.answers.get(purpose.split(':')[0], ''))
        return a(prompt) if callable(a) else a


def extract_json(text, openers='{['):
    """The first JSON value in a model answer (models wrap it in prose or code fences); `openers='{'` = the first
    object (an answer that lists something before the object asked for: GPT-6.2 on the profile)."""
    starts = sorted(i for i, ch in enumerate(text) if ch in openers)
    for start in starts:
        opener = text[start]
        closer = '}' if opener == '{' else ']'
        depth = 0
        in_str = esc = False
        for i in range(start, len(text)):
            ch = text[i]
            if in_str:
                if esc:
                    esc = False
                elif ch == '\\':
                    esc = True
                elif ch == '"':
                    in_str = False
            elif ch == '"':
                in_str = True
            elif ch == opener:
                depth += 1
            elif ch == closer:
                depth -= 1
                if depth == 0:
                    try:
                        return json.loads(text[start:i + 1])
                    except ValueError:
                        break
    return None


def json_items(text):
    """The items of a list answer, whatever it was wrapped in: a list, an object holding lists, or objects one after
    another (also what is left of a list cut at the token limit)."""
    v = extract_json(text or '')
    if isinstance(v, list):
        return v
    if not isinstance(v, dict):
        return []
    lists = [x for x in v.values() if isinstance(x, list)]
    if lists:
        return [x for part in lists for x in part]
    out, rest = [], text
    while isinstance(v, dict):
        out.append(v)
        # continue after this object: its text ends where the next opener search may start
        start = rest.index('{')
        end = _object_end(rest, start)
        if end is None:
            break
        rest = rest[end:]
        v = extract_json(rest, '{')
    return out


def _object_end(text, start):
    """The index after the first complete JSON object at or after `start`."""
    dec = json.JSONDecoder()
    while start >= 0:
        try:
            return dec.raw_decode(text, start)[1]
        except ValueError:
            start = text.find('{', start + 1)
    return None


def json_strings(text):
    """Every string VALUE of the JSON in an answer (a list, pairs, {"sentence": ["...", "..."]}); when the JSON does
    not parse (cut, or a quote not escaped), the complete quoted strings that end an item."""
    v = extract_json(text or '')
    if v is None:
        out = []
        for m in re.finditer(r'"((?:[^"\\\n]|\\.)*)"[ \t]*(?=[,\]\n}])', text or ''):
            try:
                out.append(json.loads('"%s"' % m.group(1)))
            except ValueError:
                pass
        return out

    def walk(x):
        if isinstance(x, str):
            yield x
        elif isinstance(x, (list, dict)):
            for y in (x.values() if isinstance(x, dict) else x):
                yield from walk(y)
    return list(walk(v))


def read_key(properties_path=None, name='OPENROUTER_API_KEY'):
    if os.environ.get(name):
        return os.environ[name]
    if properties_path and os.path.exists(properties_path):
        with open(properties_path, encoding='utf-8') as f:
            for line in f:
                if line.startswith(name + '='):
                    return line.split('=', 1)[1].strip()
    return None
