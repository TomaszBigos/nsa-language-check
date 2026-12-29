"""Java source as the checks need it: comments (and, on request, literals) blanked, line numbers kept."""
import re

_TOKEN = re.compile(r'"""(?:\\.|.)*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])+\'|/\*.*?\*/|//[^\n]*', re.S)


def blank_comments(src, literals=False):
    """Comments replaced by spaces of the same length; with `literals` the contents of strings and chars too. One pass
    over both, so a `//` inside a string is not a comment and a quote inside a comment opens no string."""
    def blank(m):
        t = m.group(0)
        if t[0] == '/':
            return re.sub(r'[^\n]', ' ', t)
        return t[0] + re.sub(r'[^\n]', ' ', t[1:-1]) + t[-1] if literals else t
    return _TOKEN.sub(blank, src)


def decode_escapes(src):
    r"""`\uXXXX` outside of an escaped backslash becomes its character, as javac does before anything else."""
    return re.sub(r'(?<!\\)((?:\\\\)*)\\u+([0-9a-fA-F]{4})', lambda m: m.group(1) + chr(int(m.group(2), 16)), src)
