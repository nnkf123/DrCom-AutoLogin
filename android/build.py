"""Build a test APK with Android SDK, Kotlin CLI, Python 3.10+ and JDK 21."""
import os, subprocess, zipfile, hashlib, shutil
from pathlib import Path

os.chdir(Path(__file__).resolve().parent)
out = Path("build")
out.mkdir(exist_ok=True)
sdk = Path(os.environ.get("ANDROID_HOME", "."))
tools = Path(os.environ.get("BUILD_TOOLS", sdk/"build-tools/37.0.0"))
android = Path(os.environ.get("ANDROID_JAR", sdk/"platforms/android-37/android.jar"))
if not android.exists() and (sdk/"platforms/android-37.0/android.jar").exists():
    android = sdk/"platforms/android-37.0/android.jar"
if not android.is_file() or not (tools/"lib/d8.jar").is_file():
    raise SystemExit("Check ANDROID_HOME, ANDROID_JAR and BUILD_TOOLS")
kt = Path(os.environ.get("KOTLIN_LIB", Path(shutil.which("kotlinc") or ".").resolve().parent.parent/"lib"))
stdlib = kt/"kotlin-stdlib.jar"
compiler = [kt/(name+".jar") for name in ("compiler","kotlin-stdlib","kotlin-reflect","kotlin-script-runtime","annotations","trove4j","kotlinx-coroutines-core-jvm")]
classpath = os.pathsep.join(map(str,compiler)) if compiler[0].exists() else str(kt/"*")
def run(*args):
    subprocess.run(list(map(str,args)),check=True)
def compile_kt(target, *src):
    run("java","-cp",classpath,"org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
        "-no-stdlib","-no-reflect","-jvm-target","17","-cp",str(stdlib)+os.pathsep+str(android),*src,"-d",out/target)

compile_kt("tests.jar","src/Policy.kt","src/UiPolicy.kt","tests/PolicyTest.kt","tests/AutoTest.kt")
run("java","-cp",str(out/"tests.jar")+os.pathsep+str(stdlib),"org.lightlink.portal.PolicyTestKt")
# Network settings are enrolled at runtime, never read from the build environment.
compile_kt("app.jar", *sorted(Path("src").glob("*.kt")))
run(tools/"aapt2","compile","--dir","res","-o",out/"res.zip")
run(tools/"aapt2","link","-I",android,"--manifest","AndroidManifest.xml","-o",out/"base.apk",out/"res.zip")
run("java","-cp",tools/"lib/d8.jar","com.android.tools.r8.D8","--release","--min-api","31",
    "--lib",android,"--output",out/"dex.zip",out/"app.jar",stdlib)
with zipfile.ZipFile(out/"base.apk","a") as apk, zipfile.ZipFile(out/"dex.zip") as dex:
    for name in dex.namelist():
        if name.endswith(".dex"):
            apk.writestr(name,dex.read(name))
run(tools/"zipalign","-f","4",out/"base.apk",out/"aligned.apk")
key = Path.home()/".lightlink-build"/"test.jks"
key.parent.mkdir(exist_ok=True)
if not key.exists():
    run("keytool","-genkeypair","-keystore",key,"-alias","test","-storepass","android","-keypass","android",
        "-keyalg","RSA","-keysize","3072","-validity","3650","-dname","CN=LightLink Local Test")
sign = ["java","-jar",tools/"lib/apksigner.jar"]
apk = out/"LightLink-test.apk"
run(*sign,"sign","--ks",key,"--ks-pass","pass:android","--out",apk,out/"aligned.apk")
run(*sign,"verify","--verbose",apk)
print(apk,hashlib.sha256(apk.read_bytes()).hexdigest())
