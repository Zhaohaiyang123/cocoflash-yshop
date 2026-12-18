"""Compile the production policy into a fresh directory; no database or cache."""
import os
from pathlib import Path
import subprocess
import shutil
import sys
import tempfile

root = Path(__file__).resolve().parents[2]
home = os.environ.get('JAVA_HOME')
if not home and sys.platform == 'darwin':
    result = subprocess.run(['/usr/libexec/java_home', '-v', '17'], capture_output=True, text=True)
    if result.returncode == 0:
        home = result.stdout.strip()
javac = str(Path(home) / 'bin/javac') if home else shutil.which('javac')
java = str(Path(home) / 'bin/java') if home else shutil.which('java')
if not java or not javac:
    raise SystemExit('Java 17 JDK required: set JAVA_HOME or put java and javac on PATH')
try:
    for executable in (java, javac):
        version = subprocess.run([executable, '-version'], capture_output=True, text=True, check=True)
        if not __import__('re').search(r'\b17(?:[.\s"+]|$)', version.stdout + version.stderr):
            raise ValueError()
except (OSError, subprocess.CalledProcessError, ValueError):
    raise SystemExit('Java 17 JDK required: set JAVA_HOME or put Java 17 java and javac on PATH')
source = root / 'yshop-drink-boot3/yshop-module-mall/yshop-module-order-biz/src/main/java/co/yixiang/yshop/module/order/service/cocoflash/OrdinaryAfterSaleDecisionPolicy.java'
with tempfile.TemporaryDirectory() as output:
    subprocess.run([javac, '-J-XX:TieredStopAtLevel=1', '-d', output, str(source), str(Path(__file__).with_name('DecisionPolicyExercise.java'))], check=True)
    subprocess.run([java, '-XX:TieredStopAtLevel=1', '-cp', output, 'DecisionPolicyExercise'], check=True)
