"""Windows command-line build with JDK 21, Android 35 and Kotlin."""
import argparse, os, re, subprocess, zipfile, sys
from pathlib import Path
from deps import root, cache, download, runtime, robolectric, junit
parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
parser.add_argument('--test', action='store_true', help='Run JVM tests and check APK contents')
parser.add_argument('--android-test', action='store_true', help='Run Android tests with Robolectric')
parser.add_argument('--check', action='store_true', help='Skip packaging and signing')
args = parser.parse_args()
os.chdir(root)
build = root/'build'
src = root/'src/main'
jdk = Path(os.environ['JAVA_HOME'])/'bin'
sdk = Path(os.environ['ANDROID_HOME'])
platform = Path(os.environ.get('ANDROID_JAR',sdk/'platforms/android-35/android.jar'))
bt = Path(os.environ.get('BUILD_TOOLS',sdk/'build-tools/35.0.0'))
if not platform.exists() and (build/'android.jar').exists():
    platform = build/'android.jar'
if not bt.exists() and (build/'android-15').exists():
    bt = build/'android-15'
java = jdk/'java.exe'
def run(*args):
    subprocess.run(list(map(str,args)),check=True)
deps = download()
libs = deps[:len(runtime)]
# Shrink only the standalone barcode library. No rewriting of the app or network stack.
core = next(lib for lib in libs if lib.name.startswith('core-'))
reader = build/'qr-reader.jar'
run(java,'-cp',bt/'lib/d8.jar','com.android.tools.r8.R8','--classfile','--release',
    '--lib',platform,'--pg-conf',root/'scanner.pro','--output',reader,core)
libs[libs.index(core)] = reader
def cp(files): return os.pathsep.join(map(str,files))
def compile_kotlin(classpath,sources,out,*options):
    run(java,'-cp',cp(deps),'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect',
        '-language-version','2.0','-jvm-target','1.8','-classpath',cp(classpath+[platform]),*options,*sources,'-d',out)
classes = build/'app.jar'
sources=[p for p in (src/'kotlin').rglob('*.kt') if p.name!='CardSelfCheck.kt']
local_card = root/'CardConfig.local.kt'
sources.append(local_card if local_card.is_file() else root/'CardConfig.kt')
compile_kotlin(libs,sources,classes)
tests = build/'tests.jar'
if args.test:
    from deps import fetch
    testlib = fetch('org.json:json:20250517')
    compile_kotlin(libs+[classes,testlib],[root/'src/test'],tests,'-Xfriend-paths='+str(classes))
    run(java,'-cp',cp(libs+[classes,tests,testlib,platform]),'cn.cqupt.apptong.TestsKt')
if args.check and not args.android_test: sys.exit()
res = build/'res.zip'
run(bt/'aapt2.exe','compile','--dir',src/'res','-o',res)
unsigned = build/'unsigned.apk'
run(bt/'aapt2.exe','link','-I',platform,'--manifest',src/'AndroidManifest.xml','-o',unsigned,res)
if args.android_test:
    config = build/'test-config/com/android/tools/test_config.properties'
    config.parent.mkdir(parents=True,exist_ok=True)
    config.write_text(f'android_resource_apk={unsigned.as_uri()}\n'
                      f'android_merged_manifest={(src/"AndroidManifest.xml").as_uri()}\n'
                      'android_custom_package=cn.cqupt.apptong\n',encoding='ascii')
    android, *runner = download(robolectric+junit)
    classpath = libs+[classes]+runner
    tests = build/'android-tests.jar'
    compile_kotlin(classpath,[root/'src/androidTest'],tests,f'-Xfriend-paths={classes}')
    run(java,f'-Drobolectric.dependency.dir={cache}','-cp',cp(classpath+[tests,build/'test-config',android]),
        'org.junit.runner.JUnitCore','cn.cqupt.apptong.AttendanceTest')
    if args.check: sys.exit()
dex = build/'dex.zip'
run(java,'-cp',bt/'lib/d8.jar','com.android.tools.r8.D8','--release','--min-api','26',
    '--lib',platform,'--output',dex,classes,*libs)
with zipfile.ZipFile(unsigned,'a',zipfile.ZIP_DEFLATED,compresslevel=9) as apk, zipfile.ZipFile(dex) as compiled:
    for name in compiled.namelist():
        if name.endswith('.dex'): apk.writestr(name,compiled.read(name))
    for lib in libs:
        with zipfile.ZipFile(lib) as jar:
            for name in jar.namelist():
                if name.endswith('publicsuffixes.gz'): apk.writestr(name,jar.read(name))
if args.test:
    with zipfile.ZipFile(unsigned) as apk:
        if apk.testzip() or any(name.endswith('.so') for name in apk.namelist()):
            raise SystemExit('Corrupt package or unexpected native library')
        if 'assets/campus.json' in apk.namelist():
            raise SystemExit('Unexpected radar map packaging')
        excluded = (b'mockwebserver',b'radaractivity',b'radardispatcher',b'/test/radar/',
                    b'qrcodewriter;',b'multiformatreader;',b'org/robolectric/')
        for name in apk.namelist():
            if not name.endswith('.dex'): continue
            code = apk.read(name).lower()
            if any(marker in code for marker in excluded):
                raise SystemExit('Unexpected test code or unused barcode library code in ' + name)
            if any(marker in code for marker in (b'vpnservice', b'sparevpn', b'vpn.cqupt.edu.cn',
                                                  b'easyconnect', b'vpnengine', b'io/dcloud')):
                raise SystemExit('Unexpected legacy runtime or VPN code in ' + name)
    info = subprocess.check_output([bt/'aapt2.exe','dump','badging',unsigned])
    permissions = set(re.findall(rb"uses-permission[^:]*: name='([^']+)'", info))
    expected = {b'android.permission.INTERNET',b'android.permission.POST_NOTIFICATIONS',
                b'android.permission.VIBRATE',b'android.permission.CAMERA',
                b'android.permission.ACCESS_COARSE_LOCATION',b'android.permission.ACCESS_FINE_LOCATION'}
    if permissions != expected:
        raise SystemExit(f'Unexpected permission list: {permissions}')
    print('PASS APK contents and permissions')
aligned = build/'aligned.apk'
run(bt/'zipalign.exe','-f','4',unsigned,aligned)
signer = bt/'lib/apksigner.jar'
key = Path(os.environ.get('APP_KEYSTORE',root/'local.p12'))
if 'APP_KEYSTORE' not in os.environ:
    os.environ['APP_STORE_PASSWORD']='android'
    if not key.exists():
        run(jdk/'keytool.exe','-genkeypair','-keystore',key,'-storepass:env','APP_STORE_PASSWORD',
            '-alias','local','-keyalg','RSA','-keysize','3072','-validity','10000','-dname','CN=AppTong Local')
out = build/'AppTong-2.0.apk'
run(java,'-jar',signer,'sign','--ks',key,'--ks-pass','env:APP_STORE_PASSWORD','--out',out,aligned)
run(java,'-jar',signer,'verify','--verbose',out)
print(out,out.stat().st_size,'bytes')
if out.stat().st_size >= 50_000_000: raise SystemExit('APK exceeds 50 MB')
