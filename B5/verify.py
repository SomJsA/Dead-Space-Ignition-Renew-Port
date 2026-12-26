"""Validate the B5 source tree and optional nearby program archives."""
from pathlib import Path
from hashlib import sha256
from zipfile import ZipFile
import argparse
import json
from apply import HERE, verify

def check_program(path,info):
    h=sha256()
    with path.open('rb') as reader:
        for chunk in iter(lambda:reader.read(1024*1024),b''):h.update(chunk)
    if h.hexdigest()!=info['sha256'] or path.stat().st_size!=info['bytes']:
        raise ValueError('Program archive mismatch '+str(path))
    with ZipFile(path) as z:
        if z.testzip() is not None or len(z.namelist())!=len(set(z.namelist())):
            raise ValueError('Invalid archive '+str(path))
    print('Program OK',path.name)

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--packages',type=Path)
    args=parser.parse_args()
    files=verify()
    meta=json.loads((HERE/'B5.json').read_text('utf8'))
    print('Source OK',meta['edition'],len(files)+1)
    if args.packages:
        for item in meta['programs'].values():
            check_program(args.packages/item['file'],item)