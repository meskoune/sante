#!/usr/bin/env python3
"""Build manuel Santé 3.2.0 (Kotlin natif + AndroidX Health Connect).

Sans Gradle : aapt2 + compilateur Kotlin + d8 + zipalign (+ apksigner si
une clé est fournie). Aucun chemin personnel et aucun secret dans ce
script : tout se configure par variables d'environnement.

Variables requises :
  ANDROID_HOME          SDK Android (build-tools 36.0.0, platform android-36)
  JAVA_HOME             JDK 17
  KOTLIN_COMPILER_JAR   kotlin-compiler-embeddable-2.0.20.jar
  KOTLIN_STDLIB_JAR     kotlin-stdlib-2.0.20.jar
  TROVE_JAR             trove4j jar (requis par le compilateur embarqué)
  ANNOTATIONS_JAR       annotations-13.0.jar
  COROUTINES_JAR        kotlinx-coroutines-core-jvm jar
  DEPS_DIR              cache de dépendances résolu par Gradle
                        (dossier "transforms-4" du cache Gradle, contenant
                        les AAR AndroidX/coroutines transformés)

Variables optionnelles (signature avec TA propre clé) :
  SANTE_KEYSTORE, SANTE_KEYSTORE_PASSWORD, SANTE_KEY_ALIAS, SANTE_KEY_PASSWORD
  Sans elles, l'APK produit dans build/ n'est pas signé.

Le chemin simple reste Android Studio / Gradle (build.gradle.kts fournis) :
ce script reproduit le build manuel utilisé pour l'APK publié, à partir
du même cache de dépendances. NE JAMAIS publier ta clé de signature ni
ses mots de passe dans un dépôt.
"""
import os, glob, subprocess, shutil, sys, zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))

def required(name):
    value = os.environ.get(name)
    if not value:
        sys.exit(f'Définir la variable d\'environnement {name} (voir en-tête).')
    return value

ANDROID_HOME = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
if not ANDROID_HOME:
    sys.exit('Définir ANDROID_HOME (SDK Android).')
JAVA_HOME = required('JAVA_HOME')
KOTLIN_COMPILER = required('KOTLIN_COMPILER_JAR')
KOTLIN_STDLIB = required('KOTLIN_STDLIB_JAR')
TROVE = required('TROVE_JAR')
ANNOTATIONS = required('ANNOTATIONS_JAR')
COROUTINES = required('COROUTINES_JAR')
DEPS = required('DEPS_DIR')
for path in [KOTLIN_COMPILER, KOTLIN_STDLIB, TROVE, ANNOTATIONS, COROUTINES]:
    if not os.path.isfile(path):
        sys.exit(f'Fichier introuvable : {path}')

BT = os.path.join(ANDROID_HOME, 'build-tools', '36.0.0')
JAVA = os.path.join(JAVA_HOME, 'bin', 'java')
JAVAC = os.path.join(JAVA_HOME, 'bin', 'javac')
ANDROID_JAR = os.path.join(ANDROID_HOME, 'platforms', 'android-36', 'android.jar')
OUT_DIR = os.path.join(ROOT, 'build')
OUT = os.path.join(OUT_DIR, 'Sante-v3.2.0.apk')
W = os.path.join(OUT_DIR, 'work')
shutil.rmtree(W, ignore_errors=True)
os.makedirs(os.path.join(W, 'flat')); os.makedirs(os.path.join(W, 'gen'))
os.makedirs(os.path.join(W, 'classes')); os.makedirs(os.path.join(W, 'dex'))
os.makedirs(OUT_DIR, exist_ok=True)
ENV = dict(os.environ, JAVA_HOME=JAVA_HOME,
           PATH=os.path.join(JAVA_HOME, 'bin') + ':' + os.environ.get('PATH', ''))

def run(cmd):
    print('+', ' '.join(cmd[:6]), '...' if len(cmd) > 6 else '')
    r = subprocess.run(cmd, capture_output=True, text=True, env=ENV)
    if r.returncode != 0:
        print(r.stdout[-3000:]); print(r.stderr[-3000:])
        sys.exit(f'FAILED rc={r.returncode}: {cmd[0]}')
    return r

# Manifeste fusionné : package + service Health Connect de la librairie.
with open(os.path.join(ROOT, 'app/src/main/AndroidManifest.xml')) as f:
    man = f.read()
man = man.replace(
    '<manifest xmlns:android="http://schemas.android.com/apk/res/android">',
    '<manifest xmlns:android="http://schemas.android.com/apk/res/android"'
    ' package="com.amine.sante">')
service = '''        <service
            android:name="androidx.health.platform.client.impl.sdkservice.HealthDataSdkService"
            android:enabled="true"
            android:exported="true">
            <intent-filter>
                <action android:name="androidx.health.platform.client.ACTION_BIND_SDK_SERVICE" />
            </intent-filter>
        </service>
    </application>'''
man = man.replace('    </application>', service)
with open(os.path.join(W, 'AndroidManifest.xml'), 'w') as f:
    f.write(man)

# aapt2 compile : ressources app + ressources AAR des dépendances.
aar_res = []
for name in ['annotation-experimental-1.3.0', 'connect-client-1.1.0-alpha12',
             'core-1.12.0', 'core-ktx-1.12.0', 'lifecycle-runtime-2.3.1',
             'lifecycle-viewmodel-2.3.0', 'savedstate-1.1.0']:
    aar_res += glob.glob(os.path.join(DEPS, '*', 'transformed', name, 'res'))
print('AAR res dirs:', len(aar_res))
res_dirs = [os.path.join(ROOT, 'app/src/main/res')] + aar_res
for i, rd in enumerate(res_dirs):
    run([os.path.join(BT, 'aapt2'), 'compile', '--dir', rd,
         '-o', os.path.join(W, 'flat', f'{i}.zip')])

flats = sorted(glob.glob(os.path.join(W, 'flat', '*.zip')))
run([os.path.join(BT, 'aapt2'), 'link',
     '-o', os.path.join(W, 'unsigned.apk'),
     '-I', ANDROID_JAR,
     '--manifest', os.path.join(W, 'AndroidManifest.xml'),
     '--min-sdk-version', '26', '--target-sdk-version', '36',
     '--version-code', '32', '--version-name', '3.2.0',
     '--java', os.path.join(W, 'gen'),
     '--extra-packages',
     'androidx.core:androidx.lifecycle.runtime:androidx.lifecycle.viewmodel'
     ':androidx.savedstate:androidx.activity:androidx.health.connect.client',
     '--auto-add-overlay'] + flats)

rjava = glob.glob(os.path.join(W, 'gen', '**', '*.java'), recursive=True)
run([JAVAC, '-source', '17', '-target', '17',
     '-d', os.path.join(W, 'classes')] + rjava)

# Stubs de compilation lifecycle-common (seul le dex est dans le cache).
stub_dir = os.path.join(W, 'stubs', 'androidx', 'lifecycle')
os.makedirs(stub_dir, exist_ok=True)
stubs = {
    'Lifecycle.java':
        'package androidx.lifecycle;\n'
        'public abstract class Lifecycle {\n'
        '  public enum Event { ON_CREATE, ON_START, ON_RESUME, ON_PAUSE,'
        ' ON_STOP, ON_DESTROY, ON_ANY }\n'
        '  public enum State { DESTROYED, INITIALIZED, CREATED, STARTED,'
        ' RESUMED }\n'
        '  public abstract void addObserver(LifecycleObserver observer);\n'
        '  public abstract void removeObserver(LifecycleObserver observer);\n'
        '  public abstract State getCurrentState();\n}\n',
    'LifecycleObserver.java':
        'package androidx.lifecycle;\n'
        'public interface LifecycleObserver {}\n',
    'LifecycleOwner.java':
        'package androidx.lifecycle;\n'
        'public interface LifecycleOwner { Lifecycle getLifecycle(); }\n',
}
for name, content in stubs.items():
    with open(os.path.join(stub_dir, name), 'w') as f:
        f.write(content)
os.makedirs(os.path.join(W, 'stub-classes'), exist_ok=True)
run([JAVAC, '-d', os.path.join(W, 'stub-classes')] +
    glob.glob(os.path.join(W, 'stubs', '**', '*.java'), recursive=True))

cp = [ANDROID_JAR, os.path.join(W, 'stub-classes')] + \
    sorted(glob.glob(os.path.join(DEPS, '*', 'transformed', '*-api.jar'))) + \
    sorted(glob.glob(os.path.join(DEPS, '*', 'transformed', '*-runtime.jar'))) + \
    [KOTLIN_STDLIB, COROUTINES, os.path.join(W, 'classes')]
sources = sorted(glob.glob(os.path.join(
    ROOT, 'app/src/main/java/com/amine/sante/*.kt')))
print('sources:', [os.path.basename(s) for s in sources])
compiler_cp = [KOTLIN_COMPILER, KOTLIN_STDLIB, ANNOTATIONS, COROUTINES, TROVE]
run([JAVA, '-Xmx384m', '-cp', ':'.join(compiler_cp),
     'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
     '-classpath', ':'.join(cp),
     '-d', os.path.join(W, 'classes'),
     '-jvm-target', '17', '-no-stdlib', '-no-reflect'] + sources)

class_files = glob.glob(os.path.join(W, 'classes', '**', '*.class'),
                        recursive=True)
print('class files:', len(class_files))
run([os.path.join(BT, 'd8'), '--lib', ANDROID_JAR, '--min-api', '26',
     '--output', os.path.join(W, 'dex')] + class_files)

dep_dex = [d for d in sorted(glob.glob(
    os.path.join(DEPS, '**', '*_dex', 'classes.dex'), recursive=True))
    if 'annotations-13.0_dex' not in d]
print('dep dex count:', len(dep_dex))

# Ressources runtime requises : builtins Kotlin + ServiceLoader coroutines
# (Dispatchers.Main), lues depuis les jars de dépendances fournis.
runtime_entries = {}
for jar in [KOTLIN_STDLIB] + sorted(glob.glob(
        os.path.join(DEPS, '**', 'kotlinx-coroutines-android*.jar'),
        recursive=True)):
    with zipfile.ZipFile(jar) as z:
        for name in z.namelist():
            if (name.startswith('META-INF/services/')
                    or name.startswith('kotlin/')
                    or name == 'DebugProbesKt.bin'):
                runtime_entries.setdefault(name, z.read(name))

with zipfile.ZipFile(os.path.join(W, 'unsigned.apk')) as zin, \
     zipfile.ZipFile(os.path.join(W, 'assembled.apk'), 'w',
                     zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        zout.writestr(item, zin.read(item.filename))
    zout.write(os.path.join(W, 'dex', 'classes.dex'), 'classes.dex')
    for i, d in enumerate(dep_dex, start=2):
        zout.write(d, f'classes{i}.dex')
    for name, data in sorted(runtime_entries.items()):
        zout.writestr(name, data)
    # Assets (GIF du défi doux 14 jours, v3.1.0)
    assets_dir = os.path.join(ROOT, 'app/src/main/assets')
    for dirpath, _dirs, files in os.walk(assets_dir):
        for fn in sorted(files):
            full = os.path.join(dirpath, fn)
            arc = 'assets/' + os.path.relpath(full, assets_dir)
            zout.write(full, arc)

run([os.path.join(BT, 'zipalign'), '-f', '-p', '4',
     os.path.join(W, 'assembled.apk'), os.path.join(W, 'aligned.apk')])

keystore = os.environ.get('SANTE_KEYSTORE')
if keystore:
    run([os.path.join(BT, 'apksigner'), 'sign', '--ks', keystore,
         '--ks-pass', 'pass:' + os.environ.get('SANTE_KEYSTORE_PASSWORD', ''),
         '--ks-key-alias', os.environ.get('SANTE_KEY_ALIAS', ''),
         '--key-pass', 'pass:' + os.environ.get('SANTE_KEY_PASSWORD', ''),
         '--out', OUT, os.path.join(W, 'aligned.apk')])
    run([os.path.join(BT, 'apksigner'), 'verify', '--verbose',
         '--print-certs', OUT])
else:
    shutil.copy(os.path.join(W, 'aligned.apk'), OUT)
    print('ATTENTION : APK non signé (définir SANTE_KEYSTORE etc. pour signer).')

run([os.path.join(BT, 'aapt2'), 'dump', 'badging', OUT])
print('APK:', OUT, os.path.getsize(OUT), 'bytes')
print('BUILD OK')
