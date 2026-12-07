# -*- coding: utf-8 -*-
"""连续跟题模式的整场评测：打开考试页、点开始、录 logcat，等整场跑完。"""
import subprocess, time, sys, os

ADB = r'F:\MuMuPlayer\nx_main\adb.exe'
DEV = '127.0.0.1:16384'
DIR = r'E:\+\安卓识屏答题\模拟考试'

def sh(*args):
    subprocess.run([ADB, '-s', DEV] + list(args), check=False,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

def main():
    frm = int(sys.argv[1]) if len(sys.argv) > 1 else 1
    count = int(sys.argv[2]) if len(sys.argv) > 2 else 107
    secs = int(sys.argv[3]) if len(sys.argv) > 3 else 49
    tag = sys.argv[4] if len(sys.argv) > 4 else 'cont'

    sh('shell', 'am', 'force-stop', 'com.android.browser')
    time.sleep(1.5)
    url = 'http://127.0.0.1:8899/exam.html?from=%d&count=%d&secs=%d' % (frm, count, secs)
    sh('shell', 'am', 'start', '-a', 'android.intent.action.VIEW', '-d', url, '-p', 'com.android.browser')
    time.sleep(8)
    sh('shell', 'input', 'tap', '546', '1200')
    start = time.time()
    logpath = os.path.join(DIR, 'run_%s.log' % tag)
    with open(logpath, 'w', encoding='utf-8') as f:
        p = subprocess.Popen([ADB, '-s', DEV, 'logcat', '-v', 'time',
                              '-s', 'HanakoContinuous:I', 'HanakoAutomationTrace:I',
                              'HanakoAutoProcessing:I'],
                             stdout=f, stderr=subprocess.STDOUT)
        total = count * secs + 30
        while time.time() - start < total:
            time.sleep(5)
        p.terminate()
    print('RUN_DONE %s %.1fs' % (logpath, time.time() - start), flush=True)

if __name__ == '__main__':
    main()