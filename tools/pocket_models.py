"""Prepare an offline folder for Pocket Graph. Run with Python 3 and requests."""
import concurrent.futures
import hashlib
import json
from pathlib import Path
import sys
import time
import requests

root = Path(__file__).resolve().parents[1]
manifest = json.loads((root / 'app/src/main/assets/pocket-moss.json').read_text())
dest = Path(sys.argv[1]) if len(sys.argv) > 1 else root.parent / 'MOSS-S24'
dest.mkdir(exist_ok=True, parents=True)


def verify(path, item):
    if path.stat().st_size != item['bytes']:
        raise ValueError(f'{path.name}: wrong size')
    digest = hashlib.sha256()
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(4 << 20), b''):
            digest.update(chunk)
    if digest.hexdigest() != item['sha256']:
        raise ValueError(f'{path.name}: SHA-256 mismatch')
    print('Verified', path.name, path.stat().st_size, digest.hexdigest(), flush=True)


def download(item):
    target = dest / item['local']
    if target.exists():
        return verify(target, item)
    tmp = target.with_suffix(target.suffix + '.part')
    size = item['bytes']
    for attempt in range(6):
        offset = tmp.stat().st_size if tmp.exists() else 0
        if offset >= size:
            break
        try:
            headers = {'Range': f'bytes={offset}-'} if offset else {}
            with requests.get(item['url'], stream=True, timeout=(20, 100), headers=headers) as r:
                r.raise_for_status()
                if r.status_code == 206:
                    if not r.headers.get('Content-Range','').startswith(f'bytes {offset}-'):
                        raise ValueError('Unexpected partial response')
                else:
                    offset = 0
                print('Downloading', target.name, 'at', offset, flush=True)
                with tmp.open('ab' if offset else 'wb') as out:
                    for chunk in r.iter_content(2 << 20):
                        if out.tell() + len(chunk) > size:
                            raise ValueError('Unexpected file length')
                        out.write(chunk)
        except requests.RequestException as ex:
            print('Retry', target.name, type(ex).__name__, getattr(ex.response,'status_code',None), flush=True)
            time.sleep(2 ** attempt)
    verify(tmp, item)
    tmp.rename(target)


if __name__ == '__main__':
    with concurrent.futures.ThreadPoolExecutor(3) as pool:
        list(pool.map(download, manifest['files']))
    print('All five model files verified.', flush=True)
