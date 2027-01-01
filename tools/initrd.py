"""Write a newc initramfs overlay with Python from checksum-verified Alpine archives."""
import os, sys
from pathlib import Path
root = Path(sys.argv[1])
buf = bytearray()

def entry(path, mode, body):
    name = path.encode() + b'\0'
    fields = [len(buf)+1, mode, 0, 0, 1, 0, len(body), 0, 0, 0, 0, len(name), 0]
    buf.extend(b'070701' + ''.join('%08x'%i for i in fields).encode() + name)
    buf.extend(b'\0'*(-len(buf)%4))
    buf.extend(body)
    buf.extend(b'\0'*(-len(buf)%4))

for path in sorted(root.rglob('*')):
    name = path.relative_to(root).as_posix()
    if name.startswith('.') or name.startswith('etc/') or 'ensurepip' in name: continue
    body = os.readlink(path).encode() if path.is_symlink() else path.read_bytes() if path.is_file() else b''
    entry(name, path.lstat().st_mode, body)
entry('TRAILER!!!',0,b'')
Path('assets/vm/python.cpio').write_bytes(buf)
