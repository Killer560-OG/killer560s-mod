"""Prove a diff changed only comments and whitespace in Java files.

usage: python tools/comment-only-check.py <base-ref> [paths...]
Compares every changed .java file at <base-ref> with the working tree after stripping comments
and collapsing whitespace (string, char and text-block literals kept). Exit 1 if any file's code
differs, printing the file names.
"""
import subprocess, sys, re


def strip(src: str) -> str:
    out, i, n = [], 0, len(src)
    while i < n:
        c = src[i]
        if src.startswith('"""', i):
            j = src.find('"""', i + 3)
            while j != -1 and src[j - 1] == '\\':
                j = src.find('"""', j + 1)
            j = n if j == -1 else j + 3
            out.append(src[i:j]); i = j
        elif c == '"' or c == "'":
            j = i + 1
            while j < n and src[j] != c:
                j += 2 if src[j] == '\\' else 1
            out.append(src[i:j + 1]); i = j + 1
        elif src.startswith('//', i):
            j = src.find('\n', i)
            i = n if j == -1 else j
            out.append(' ')
        elif src.startswith('/*', i):
            j = src.find('*/', i + 2)
            i = n if j == -1 else j + 2
            out.append(' ')
        else:
            out.append(c); i += 1
    return re.sub(r'\s+', ' ', ''.join(out)).strip()


def main():
    base = sys.argv[1]
    paths = sys.argv[2:]
    names = subprocess.run(['git', 'diff', '--name-only', base, '--', *paths],
                           capture_output=True, text=True, check=True).stdout.split()
    bad = []
    for f in names:
        if not f.endswith('.java'):
            bad.append(f + ' (not a .java file)')
            continue
        old = subprocess.run(['git', 'show', f'{base}:{f}'], capture_output=True)
        try:
            new = open(f, encoding='utf-8').read()
        except FileNotFoundError:
            bad.append(f + ' (deleted)'); continue
        if old.returncode != 0:
            bad.append(f + ' (new file)'); continue
        if strip(old.stdout.decode('utf-8')) != strip(new):
            bad.append(f)
    print(f'{len(names)} files changed, {len(bad)} with code changes')
    for b in bad:
        print('CODE CHANGED', b)
    sys.exit(1 if bad else 0)


if __name__ == '__main__':
    main()
