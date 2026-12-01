"""Keep the repository publication limited to runtime artifacts."""
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / 'sdk-maven'
coordinate = ROOT / 'com/ai/media/playback-android'
for pom in coordinate.glob('*/*.pom'):
    raw = pom.read_bytes()
    clean = raw.replace(b'Source-controlled GStreamer playback and native frame processing',
                        b'Android playback runtime')
    if clean != raw:
        pom.write_bytes(clean)
        for algorithm in ('md5', 'sha1', 'sha256', 'sha512'):
            pom.with_name(pom.name + '.' + algorithm).write_text(
                hashlib.new(algorithm, clean).hexdigest(), encoding='ascii')
for module in coordinate.glob('*/*.module'):
    data = json.loads(module.read_text(encoding='utf-8'))
    variants = data.get('variants', [])
    runtime = [v for v in variants if v.get('attributes', {}).get('org.gradle.docstype') != 'sources']
    if len(runtime) != len(variants) or b'\r\n' in module.read_bytes():
        data['variants'] = runtime
        module.write_bytes((json.dumps(data, indent=2, ensure_ascii=False) + '\n').encode('utf-8'))
        content = module.read_bytes()
        for algorithm in ('md5', 'sha1', 'sha256', 'sha512'):
            module.with_name(module.name + '.' + algorithm).write_text(
                hashlib.new(algorithm, content).hexdigest(), encoding='ascii')

manifest_path = ROOT / 'playback-sdk.json'
manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
directory = coordinate / manifest['version']
files = {name: hashlib.sha256((directory / name).read_bytes()).hexdigest()
         for name in manifest['files'] if '-sources.jar' not in name}
public = {'version': manifest['version'], 'smbEnabled': manifest['smbEnabled'], 'files': files}
manifest_path.write_text(json.dumps(public, indent=2) + '\n', encoding='utf-8')
