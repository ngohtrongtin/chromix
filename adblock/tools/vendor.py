#!/usr/bin/env python3
"""Copy the required, unmodified uBO dependency closure from an external checkout."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil

REVISION = '5934db2a0437a50182c4a8f3da2e0941cf806253'
ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / 'vendor' / 'ublock'
MANIFEST = ROOT / 'vendor' / 'manifest.json'


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path)
    parser.add_argument('--punycode-license', type=Path)
    parser.add_argument('--mpl-license', type=Path)
    parser.add_argument('--verify', action='store_true')
    args = parser.parse_args()
    if args.verify:
        manifest = json.loads(MANIFEST.read_text())
        for name, expected in manifest['files'].items():
            assert digest(ROOT / 'vendor' / name) == expected, name
        actual = {str(p.relative_to(ROOT / 'vendor')) for p in (ROOT / 'vendor').rglob('*') if p.is_file() and p != MANIFEST}
        assert actual == set(manifest['files']), 'Unrecorded/missing vendor files'
        print(f"Verified {len(actual)} vendor files at {manifest['revision']}")
        return
    if args.source is None or args.punycode_license is None or args.mpl_license is None:
        parser.error('--source, --punycode-license and --mpl-license must point to verified external inputs')
    source = args.source.resolve()
    pending = [source / name for name in [
        'src/js/static-net-filtering.js', 'src/js/static-filtering-io.js',
        'src/js/static-filtering-parser.js',
        'src/js/cosmetic-filtering.js', 'src/js/contentscript-extra.js',
        'src/js/redirect-resources.js', 'src/js/resources/scriptlets.js', 'src/js/make-scriptlets.js',
    ]]
    seen = set()
    imports = re.compile(r'''(?:from\s*|import\s*(?:\(\s*)?)["'](\.[^"']+)["']''')
    while pending:
        path = pending.pop().resolve()
        if path in seen:
            continue
        path.relative_to(source)
        seen.add(path)
        for dependency in imports.findall(path.read_text()):
            # The generated cosmetic adapter supplies these narrow platform ports.
            # Keep the original file intact without pulling in the extension background.
            if path == source / 'src/js/cosmetic-filtering.js' and dependency in ('./logger.js', './background.js'):
                continue
            pending.append((path.parent / dependency).resolve())
    seen.update(source / name for name in ['src/js/scriptlet-begin.template.js', 'src/js/scriptlet.template.js', 'src/js/scriptlet-end.template.js', 'LICENSE.txt', 'src/lib/csstree/LICENSE', 'src/lib/regexanalyzer/README.md'])
    selected = json.loads((ROOT / 'core/redirect-selection.json').read_text())
    seen.update(source / 'src/web_accessible_resources' / item['name'] for item in selected)
    if DEST.exists():
        raise SystemExit('Vendor directory already exists; verify it or review an explicit upgrade separately')
    for path in sorted(seen):
        target = DEST / path.relative_to(source)
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(path, target)
    psl = ROOT.parent / 'app/src/main/resources/io/github/chromix/public_suffix_list.dat'
    shutil.copyfile(psl, ROOT / 'vendor/public_suffix_list.dat')
    shutil.copyfile(ROOT.parent / 'app/src/main/assets/licenses/public-suffix-list.txt', ROOT / 'vendor/PSL-LICENSE.txt')
    shutil.copyfile(args.punycode_license, ROOT / 'vendor/PUNYCODE-LICENSE.txt')
    shutil.copyfile(args.mpl_license, ROOT / 'vendor/MPL-2.0.txt')
    shutil.copyfile(source / 'LICENSE.txt', ROOT / 'LICENSE.txt')
    files = {str(p.relative_to(ROOT / 'vendor')): digest(p) for p in sorted((ROOT / 'vendor').rglob('*')) if p.is_file()}
    MANIFEST.write_text(json.dumps({
        'repository': 'https://github.com/gorhill/uBlock',
        'revision': REVISION,
        'modifications': [],
        'pslRevision': '87a2c1b8de5886a133ff4da21b2aa6fec88d8739',
        'additionalSources': {
            'PUNYCODE-LICENSE.txt': 'https://github.com/mathiasbynens/punycode.js/blob/38c8d3131a82567bfef18da09f7f4db68c84f8a3/LICENSE-MIT.txt',
            'MPL-2.0.txt': 'https://www.mozilla.org/media/MPL/2.0/index.815ca599c9df.txt',
        },
        'files': files,
    }, indent=2) + '\n')
    print(f'Copied {len(files)} files; upstream sources are unmodified')


if __name__ == '__main__':
    main()
