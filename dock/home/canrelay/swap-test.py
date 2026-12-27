"""Needs root: the port is swapped under a stand-in for KSW's service and given back. python3 -I swap-test.py ./canrelay"""
import os, pty, select, signal, socket, subprocess, sys, threading, time, tty
P = '/tmp/ttyFAKE1'; open(P, 'w').close(); m, s = pty.openpty(); tty.setraw(s)
subprocess.check_call(['mount', '--bind', os.ttyname(s), P])
SVC = "import os,sys\nf=os.open(sys.argv[1],os.O_RDWR|os.O_NOCTTY)\nassert os.isatty(f)\nwhile True:\n b=os.read(f,128)\n open('/tmp/svc.log','ab').write(b)\n os.write(f,b'K')"
cur = None; stop = False
def keeper():  # Android starts a persistent app again when it dies
    global cur
    while not stop: cur = subprocess.Popen(['com.fake.pms'.ljust(1), '-c', SVC, P], executable=sys.executable); cur.wait(); time.sleep(.3)
open('/tmp/svc.log', 'wb').close(); threading.Thread(target=keeper, daemon=True).start(); time.sleep(.6)
def got(): d = open('/tmp/svc.log', 'rb').read(); open('/tmp/svc.log', 'wb').close(); return d
def msg(cmd, d): b = bytes([0, cmd, len(d)]) + bytes(d); return b'\xf2' + b + bytes([~sum(b) & 255])
raw, ok = msg(0xA1, [0x1D, 0, 0, 3, 0x4A, 0, 0, 1, 7]), msg(0x1C, [1])
os.write(m, raw + ok); time.sleep(.3); assert got() == raw + ok, 'direct before'
def relay(*a):
    p = subprocess.Popen([sys.argv[1], '-m', '-p', 'com.fake.pms', *a, P], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True); time.sleep(1.5); got(); os.write(m, raw + ok); time.sleep(.4); g = got()
    if g != ok: p.kill(); print(g, p.stderr.read())
    assert g == ok, 'raw kept away from the service'; return p
def back(why): time.sleep(1.2); got(); os.write(m, raw + ok); time.sleep(.4); assert got() == raw + ok, 'direct again after ' + why; assert open('/proc/mounts').read().count(P) == 1
p = relay('-t', '3'); p.wait(6); back('the time limit')
p = relay(); p.send_signal(signal.SIGTERM); p.wait(4); back('stop')
p = relay(); os.kill(int(open(f'/proc/{p.pid}/task/{p.pid}/children').read()), 9); p.wait(4); back('a killed worker')
p = relay(); p.kill(); p.wait(); time.sleep(.6); back('a killed parent')
p = relay(); q = subprocess.run([sys.argv[1], '-m', '-p', 'com.fake.pms', P], capture_output=True, text=True); assert q.returncode == 1 and 'already running' in q.stderr; os.write(m, ok); time.sleep(.3); assert got() == ok, 'a second start changes nothing'; p.send_signal(signal.SIGTERM); p.wait(4); back('a second start')
stop = True; cur.kill(); subprocess.call(['umount', P]); print('SWAP GOOD')
