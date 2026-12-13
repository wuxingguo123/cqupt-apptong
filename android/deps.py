from pathlib import Path
import subprocess, os, zipfile
from concurrent.futures import ThreadPoolExecutor

root = Path(__file__).resolve().parent
cache = root/'build'/'deps'
cache.mkdir(parents=True,exist_ok=True)
def fetch(dep):
    group,name,ver = dep.split(':')
    aar = group.startswith('androidx.')
    repo = 'https://dl.google.com/dl/android/maven2' if aar else 'https://repo.maven.apache.org/maven2'
    filename = f'{name}-{ver}.' + ('aar' if aar else 'jar')
    dest = cache/f'{name}-{ver}.jar'
    if not dest.exists():
        url = f"{repo}/{group.replace('.', '/')}/{name}/{ver}/{filename}"
        part = cache/(filename+'.part')
        subprocess.run(['curl.exe','--retry','3','-fsSL',url,'-o',part],check=True)
        if aar:
            with zipfile.ZipFile(part) as archive:
                classes = archive.read('classes.jar')
            part.write_bytes(classes)
        os.replace(part,dest)
    return dest

okhttp = '3.14.9'
runtime = ['org.jetbrains.kotlin:kotlin-stdlib:2.0.21',f'com.squareup.okhttp3:okhttp:{okhttp}',
           'com.squareup.okio:okio:1.17.5','org.jsoup:jsoup:1.18.3','com.google.zxing:core:3.5.3']
compiler = ['org.jetbrains.kotlin:kotlin-compiler:2.1.20','org.jetbrains.kotlin:kotlin-script-runtime:2.1.20',
            'org.jetbrains.kotlin:kotlin-reflect:1.6.10','org.jetbrains.intellij.deps:trove4j:1.0.20200330',
            'org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.8.0','org.jetbrains:annotations:13.0']
junit = ['junit:junit:4.13.2','org.hamcrest:hamcrest-core:1.3']

# JVM only. The custom build has no Gradle dependency resolver.
robolectric = [
    'org.robolectric:android-all-instrumented:15-robolectric-12650502-i7',
    *[f'org.robolectric:{name}:4.14.1' for name in (
        'robolectric','annotations','junit','pluginapi','resources','sandbox','utils','utils-reflector',
        'shadowapi','shadows-framework','plugins-maven-dependency-resolver','nativeruntime')],
    *[f'org.ow2.asm:{name}:9.7.1' for name in ('asm','asm-tree','asm-commons','asm-util','asm-analysis')],
    'androidx.test:monitor:1.7.2','androidx.test.espresso:espresso-idling-resource:3.6.1',
    'javax.inject:javax.inject:1','javax.annotation:javax.annotation-api:1.3.2',
    'com.google.guava:guava:33.3.1-jre','com.google.guava:failureaccess:1.0.2',
    'com.google.auto.value:auto-value-annotations:1.11.0','com.google.errorprone:error_prone_annotation:2.34.0',
    'org.bouncycastle:bcprov-jdk18on:1.78.1','org.conscrypt:conscrypt-openjdk-uber:2.5.2',
    'com.almworks.sqlite4java:sqlite4java:1.0.392','com.ibm.icu:icu4j:75.1','org.yaml:snakeyaml:2.3',
    'com.google.testparameterinjector:test-parameter-injector:1.18'
]

def download(dependencies=runtime+compiler):
    with ThreadPoolExecutor(max_workers=6) as pool:
        return list(pool.map(fetch,dependencies))
if __name__=='__main__': download()
