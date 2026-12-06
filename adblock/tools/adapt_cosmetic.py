#!/usr/bin/env python3
"""Generate a cosmetic engine with local platform ports; keep vendor sources intact."""
from pathlib import Path
import argparse

ROOT = Path(__file__).resolve().parents[1]
UPSTREAM = ROOT / 'vendor/ublock/src/js'
DEST = ROOT / 'core/generated'


def outputs():
    source = (UPSTREAM / 'cosmetic-filtering.js').read_text()
    for name in ['mrucache', 'uri-utils']:
        source = source.replace(f"'./{name}.js'", f"'../../vendor/ublock/src/js/{name}.js'")
    source = source.replace("import logger from './logger.js';", "import { logger, vAPI } from '../cosmetic-platform.js';")
    source = source.replace("import µb from './background.js';", "import { settings as µb } from '../cosmetic-platform.js';")
    database = (UPSTREAM / 'static-ext-filtering-db.js').read_text()
    database = "import { vAPI } from '../cosmetic-platform.js';\n" + database
    return {'cosmetic-filtering.js': source, 'static-ext-filtering-db.js': database}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--verify', action='store_true')
    args = parser.parse_args()
    for name, content in outputs().items():
        if args.verify:
            assert (DEST / name).read_text() == content, name
        else:
            DEST.mkdir(parents=True, exist_ok=True)
            (DEST / name).write_text(content)
    print('Verified cosmetic adapters' if args.verify else 'Generated cosmetic adapters (imports only)')


if __name__ == '__main__':
    main()
