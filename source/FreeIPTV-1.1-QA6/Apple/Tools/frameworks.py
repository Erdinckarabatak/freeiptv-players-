from pathlib import Path
import hashlib, subprocess,os
os.chdir(Path(__file__).resolve().parents[1])
for label,digest in [('MobileVLCKit','0d04059906962ddc9a7bd1ebaa12e1f9ae85eb2466116a97a2f46886dd27a0a9'),('TVVLCKit','b5f90c226ed54d9dc1c03901c60dc7749b74a53caace2c3047e4c0b7a063e46c')]:
    folder=Path('Vendor')/label
    folder.mkdir(parents=True,exist_ok=True)
    archive=folder/'vlc.tar.xz'
    url='https://download.videolan.org/pub/cocoapods/prod/'+label+'-3.7.3-319ed2c0-79128878.tar.xz'
    if not archive.is_file():subprocess.run(['curl','--proto','=https','--proto-redir','=https','-fLSs','-o',archive,url],check=True)
    if hashlib.sha256(archive.read_bytes()).hexdigest()!=digest:raise ValueError(label+' archive checksum')
    if not (folder/(label+'-binary')/(label+'.xcframework')).exists():subprocess.run(['tar','-xf',archive,'-C',folder],check=True)
