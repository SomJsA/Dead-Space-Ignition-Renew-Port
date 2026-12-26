"""Apply the authenticated B5 source overlay to a fresh, verified B4 source copy."""
from pathlib import Path, PurePosixPath
import argparse
import hashlib
import json
import shutil

HERE = Path(__file__).resolve().parent

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def checked(root,name):
    rel=PurePosixPath(name)
    if rel.is_absolute() or '..' in rel.parts or '\\' in name or rel.as_posix()!=name:
        raise ValueError(name)
    path=root/rel
    if not path.resolve().is_relative_to(root.resolve()):
        raise ValueError(name)
    return path

def verify():
    manifest={}
    for line in (HERE/'sources.sha256').read_text('utf8').splitlines():
        key,name=line.split('  ',1)
        if name in manifest:raise ValueError('duplicate '+name)
        path=checked(HERE,name)
        if not path.is_file() or sha(path)!=key:raise ValueError('source SHA-256 '+name)
        manifest[name]=key
    expected={p.relative_to(HERE).as_posix() for p in HERE.rglob('*') if p.is_file() and p.name!='sources.sha256'}
    if set(manifest)!=expected:raise ValueError('unexpected or missing members')
    return manifest

def apply(base,dest):
    inventory=verify()
    data=json.loads((HERE/'BASELINE.json').read_text('utf8'))
    original=base.resolve(strict=True)
    out=dest.resolve()
    if out.exists() or out.is_relative_to(original) or out.is_relative_to(HERE):
        raise ValueError('Use an empty, separate output directory')
    for name,key in data['required'].items():
        path=checked(original,name)
        if not path.is_file() or sha(path)!=key:raise ValueError('B4 source mismatch '+name)
    for name,row in data['overrides'].items():
        if inventory[name]!=row['after']:raise ValueError('B5 source mismatch '+name)
        if row['before']!=data['required'].get(name):raise ValueError('B4 override mismatch '+name)
    out.mkdir(parents=True,exist_ok=False)
    for name in sorted(set(data['required']) | set(data['overrides'])):
        src=checked(HERE if name in data['overrides'] else original,name)
        dst=checked(out,name)
        dst.parent.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(src,dst)
        expected=inventory[name] if name in data['overrides'] else data['required'][name]
        if sha(dst)!=expected:raise ValueError('read-back '+name)
    print('Source tree verified',data['edition'],len(data['required']),len(data['overrides']))

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('base',type=Path)
    parser.add_argument('out',type=Path)
    args=parser.parse_args()
    apply(args.base,args.out)