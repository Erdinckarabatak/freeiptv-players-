"""Export signed internal-only IPAs locally. Never uploads or distributes any build."""
from pathlib import Path
import os, subprocess, plistlib, tempfile, hashlib
os.chdir(Path(__file__).resolve().parents[1])
out=Path("output")
opts=plistlib.loads(Path('Internal.plist').read_bytes())
opts.update(destination='export',uploadSymbols=False)
if not opts.get('testFlightInternalTestingOnly') or opts['destination']!='export':
    raise ValueError('Expected a local internal export')
pl=out/'LocalInternal.plist'
pl.write_bytes(plistlib.dumps(opts))
for name in ['FreeIPTV','FreeIPTVTV']:
    folder=out/(name+'-Local')
    with (out/(name+'-export.log')).open('w') as log:
        subprocess.run(['xcodebuild','-exportArchive','-archivePath',out/(name+'.xcarchive'),'-exportOptionsPlist',pl,'-exportPath',folder,'-allowProvisioningUpdates'],check=True,stdout=log,stderr=subprocess.STDOUT)
    ipa=folder/(name+'.ipa')
    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run(['ditto','-x','-k',ipa,tmp],check=True)
        app=next(Path(tmp).glob('Payload/*.app'))
        subprocess.run(['codesign','--verify','--strict',app],check=True)
        db=plistlib.loads(subprocess.check_output(['security','cms','-D','-i',app/'embedded.mobileprovision'],stderr=subprocess.DEVNULL))
        appid=opts['teamID']+'.com.erdinckarabatak.freeiptvplayers'
        signing=db['Entitlements']
        if signing.get('application-identifier')!=appid or not signing.get('beta-reports-active') or signing.get('get-task-allow') or 'ProvisionedDevices' in db:
            raise ValueError('Unexpected profile')
        info=plistlib.loads((app/'Info.plist').read_bytes())
        if info['CFBundleIdentifier']!='com.erdinckarabatak.freeiptvplayers' or info['CFBundleVersion']!='3' or info['CFBundleShortVersionString']!='1.0':
            raise ValueError('Unexpected release')
        if not info.get('FreeIPTVAPIKey') or not info.get('FreeIPTVDatabase','').startswith('https://'):
            raise ValueError('Missing Firebase configuration')
        if list(app.rglob('lab-user.txt')) or b'QA.\xc5\x9eifre+2026-Only' in (app/name).read_bytes():
            raise ValueError('Lab data in app')
        if list(app.rglob('*.mkv')) or list(app.rglob('*.fiptv')) or list(app.rglob('*.mp4')) or list(app.rglob('*.xctest')) or b'IPTV_LOCAL_CLIP' in (app/name).read_bytes():
            raise ValueError('Test assets detected')
        print(name,db['Platform'],info['CFBundleShortVersionString'],info['CFBundleVersion'],'signature OK',hashlib.sha256(ipa.read_bytes()).hexdigest(),flush=True)
