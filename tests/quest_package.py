"""Check the signed Quest release against the checkout and retained Touch certificate."""
from hashlib import sha256
import json
from pathlib import Path
import re
import subprocess
import sys
import zipfile

CERT = '429472041518ce04b6198f4bac952fdf4356b99398ca35fad90b2d98635516ea'
ROOT = Path(__file__).resolve().parents[1]


def verify(apk: Path):
    certs = subprocess.check_output(['apksigner', 'verify', '--print-certs', str(apk)], text=True)
    digests = re.findall(r'certificate SHA-256 digest: ([0-9a-f]{64})', certs)
    if set(digests) != {CERT}:
        raise ValueError('Unexpected certificate')
    subprocess.run(['zipalign', '-c', '-P', '16', '4', str(apk)], check=True)
    info = subprocess.check_output(['aapt2', 'dump', 'badging', str(apk)], text=True)
    package, code, version = re.search(
        r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'", info
    ).groups()
    if package != 'local.torsher.touch.vr' or apk.name != f'Touch-VR-{version}.apk':
        raise ValueError('Package or version mismatch')
    if "launchable-activity: name='app.torsher.androidtv.QuestPanelActivity'" not in info:
        raise ValueError('Missing panel launcher')
    permissions = set(re.findall(r"uses-permission[^:]*: name='([^']+)'", info))
    expected = {'android.permission.INTERNET', 'com.oculus.permission.HAND_TRACKING',
                'org.khronos.openxr.permission.OPENXR', 'org.khronos.openxr.permission.OPENXR_SYSTEM'}
    allowed = expected | {package+'.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION',
                          'android.permission.ACCESS_NETWORK_STATE', 'android.permission.WAKE_LOCK'}
    if not expected <= permissions <= allowed:
        raise ValueError(f'Check permissions: {sorted(permissions)}')
    if 'application-debuggable' in info:
        raise ValueError('Debug build')
    with zipfile.ZipFile(apk) as archive:
        if archive.read('assets/licenses/tucaVR-MIT.txt') != (ROOT/'app/src/vr/assets/licenses/tucaVR-MIT.txt').read_bytes():
            raise ValueError('Missing stereo format attribution')
        for abi in ('arm64-v8a','x86_64'):
            for lib in ('torsher_vr','openxr_loader'):
                if not archive.read(f'lib/{abi}/lib{lib}.so').startswith(b'\x7fELF'):
                    raise ValueError('Invalid native library')
        for bundled, source in [('privacy.md','PRIVACY.md'),('privacy-en.md','docs/privacy-en.md')]:
            if archive.read('assets/'+bundled) != (ROOT/source).read_bytes():
                raise ValueError(f'Outdated notice: {source}')
        if 'openxr_loader_for_android' not in json.dumps(json.loads(archive.read('assets/licenses/artifacts.json'))):
            raise ValueError('Missing OpenXR license')
    print(package, version, code, sha256(apk.read_bytes()).hexdigest())


if __name__ == '__main__':
    verify(Path(sys.argv[1]))
