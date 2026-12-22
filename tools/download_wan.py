"""Fetch Studio's optional offline video pack. Resume only partial downloads."""
import hashlib, json, time, requests, concurrent.futures
from pathlib import Path

repo = Path(__file__).resolve().parents[1]
folder = repo.parent / 'WAN-Video'
folder.mkdir(exist_ok=True)
items = json.loads((repo / 'app/src/main/assets/pocket-wan.json').read_text())['files']

def fetch(item):
    target = folder / item['local']
    part = target.with_suffix(target.suffix + '.part')
    for attempt in range(8):
        try:
            if not target.exists():
                offset = part.stat().st_size if part.exists() else 0
                while offset < item['bytes']:
                    end = min(offset+16*1024**2,item['bytes'])-1
                    print('Downloading', target.name, offset, flush=True)
                    with requests.get(item['url'], headers={'Range': f'bytes={offset}-{end}'},
                                      timeout=(20,90),stream=True) as response:
                        response.raise_for_status()
                        if response.status_code == 206 and not response.headers.get('Content-Range','').startswith(f'bytes {offset}-'):
                            raise ValueError('Bad resume offset')
                        with part.open('ab' if response.status_code == 206 else 'wb') as out:
                            for chunk in response.iter_content(1024**2):
                                out.write(chunk)
                    if part.stat().st_size <= offset: raise IOError("Download interrupted")
                    offset = part.stat().st_size
            source = target if target.exists() else part
            if source.stat().st_size != item['bytes']:
                raise ValueError(f'Unexpected size for {source.name}')
            digest = hashlib.sha256()
            with source.open('rb') as f:
                for chunk in iter(lambda: f.read(4*1024**2), b''):
                    digest.update(chunk)
            if digest.hexdigest() != item['sha256']:
                raise ValueError('Checksum failed for '+source.name)
            if source == part:
                part.rename(target)
            print('Verified',target.name,digest.hexdigest(),flush=True)
            return
        except requests.RequestException as exc:
            print(type(exc).__name__,target.name,flush=True)
            time.sleep(3+attempt*2)
    raise RuntimeError(target.name)

with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    list(pool.map(fetch,items))
