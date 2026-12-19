"""Create a separate client test copy; do not edit a live Mac/Web or TV application."""
from pathlib import Path
import argparse, shutil
p=argparse.ArgumentParser()
p.add_argument("source",type=Path)
p.add_argument("destination",type=Path)
a=p.parse_args()
s=a.source.resolve();d=a.destination.resolve()
assert s.is_dir() and (s/"index.html").is_file() and not d.exists()
assert s not in d.parents
shutil.copytree(s,d)
html=d/"index.html";text=html.read_text()
assert "</body>" in text and "CloudPanel.js" not in text
assert 'exportBackup()' in text and 'openIdb' in text and 'selectProfile' in text
for name in ("PortableCloud.js","CloudPanel.js"):
    shutil.copyfile(Path(__file__).with_name(name),d/name)
# No Firebase endpoint/key is inserted here. Test-only, unconfigured until
# genuine per-platform browser and permission checks are complete.
html.write_text(text.replace("</body>",'<script src="PortableCloud.js"></script><script src="CloudPanel.js"></script>\n</body>',1))
print("Staged separate client; production source unchanged.")
