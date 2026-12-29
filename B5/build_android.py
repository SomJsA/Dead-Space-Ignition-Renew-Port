"""Build the Android v69 release from a verified isolated Android source tree."""
from pathlib import Path
from hashlib import sha256
import argparse
import json
import os
import subprocess

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('source',type=Path)
    parser.add_argument('config',type=Path)
    parser.add_argument('--gradle',required=True)
    parser.add_argument('--jdk',type=Path,required=True)
    parser.add_argument('--sdk',type=Path,required=True)
    parser.add_argument('--runtime',type=Path,required=True)
    parser.add_argument('--readonly-cache',type=Path)
    parser.add_argument('--dry-run',action='store_true')
    args=parser.parse_args()
    script=Path(__file__).resolve().parent
    recipe=json.loads((script/'android-build.json').read_text('utf8'))
    config=json.loads(args.config.read_text('utf8'))
    runtime=args.runtime.resolve(strict=True)
    for name,checksum in recipe['runtime'].items():
        path=runtime/name
        if sha256(path.read_bytes()).hexdigest()!=checksum:raise ValueError('Runtime mismatch '+name)
    source=args.source.resolve(strict=True)/'android/android-app'
    module=source/recipe['module']/'build.gradle'
    text=module.read_text('utf8')
    for required in ["applicationId = '" + recipe['applicationId'] + "'",'0.4.0-rc.2','versionCode = 69']:
        if required not in text:raise ValueError('Build identity '+required)
    options=[args.gradle,'-p',str(source)]
    for item in recipe['arguments']:
        if item.startswith('-P') and '=@{' in item:
            key,value=item.split('=',1)
            label=value[2:-1]
            path=runtime if label=='runtime' else Path(config[label]).resolve(strict=True)
            item=key+'='+path.as_posix()
        options.append(item)
    print('Identity',recipe['applicationId'],'versionCode 69')
    if args.dry_run:return
    env=dict(os.environ)
    env.update(ANDROID_HOME=str(args.sdk),ANDROID_SDK_ROOT=str(args.sdk),JAVA_HOME=str(args.jdk),
               PIP_NO_INDEX='1',PIP_DISABLE_PIP_VERSION_CHECK='1',
               GRADLE_USER_HOME=str(source.parent/'gradle-cache'))
    if args.readonly_cache:env['GRADLE_RO_DEP_CACHE']=str(args.readonly_cache)
    subprocess.run(options,env=env,cwd=source,check=True,timeout=900)
    module=recipe['module']
    print('Unsigned APK',source/module/'build/outputs/apk/release'/(module+'-release-unsigned.apk'))

if __name__=='__main__':main()