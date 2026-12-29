"""The relay against a make-believe controller: python3 -I test.py ./canrelay"""
import os, pty, random, select, signal, socket, subprocess, sys, time, tty
def msg(cmd, d, t=0): b = bytes([t, cmd, len(d)]) + bytes(d); return b'\xf2' + b + bytes([~sum(b) & 255])
def readall(fd, s):
    out = b''; end = time.time() + s
    while time.time() < end:
        if select.select([fd], [], [], .05)[0]: out += os.read(fd, 65536)
    return out
def run(*a):
    m, s = pty.openpty(); tty.setraw(s); p = subprocess.Popen([sys.argv[1], '-n', *a, os.ttyname(s)], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    ksw = os.open(p.stdout.readline().strip(), os.O_RDWR | os.O_NOCTTY); c = socket.socket(socket.AF_UNIX); c.connect('\0canrelay'); time.sleep(.1); return m, ksw, c, p
def lines(c):
    c.settimeout(.3); b = b''
    try:
        while True:
            x = c.recv(65536)
            if not x: break
            b += x
    except TimeoutError: pass
    return b.decode().split('\n')[:-1]
r = random.Random(1); m, ksw, c, p = run('-r')
assert readall(m, .3) == msg(0x70, [0x0F, 1, 0]), 'asks for raw'
# 3000 mixed messages at the full line speed, cut anywhere, with noise between: the rest arrives byte for byte, in order.
rest, raws, stream = b'', [], b''
for i in range(3000):
    k = r.random()
    if k < .8: d = [0x1D, 0, 0, r.randrange(8), r.randrange(256), 0, 0, 8] + [r.randrange(256) for _ in range(8)]; stream += msg(0xA1, d); raws.append('-'.join('%02X' % x for x in d))
    elif k < .97: x = msg(r.choice([0xA1, 0x1C, 0x11]), [r.choice([0x19, 0x10, 0x12])] + [r.randrange(256) for _ in range(r.randrange(17))]); stream += x; rest += x
    else: x = bytes(r.randrange(0xF2) for _ in range(r.randrange(1, 6))); stream += x; rest += x
got, back, i, t0 = b'', b'', 0, time.time()
while i < len(stream):
    n = r.randrange(1, 90); os.write(m, stream[i:i + n]); i += n; time.sleep(max(0, t0 + i / 11520 - time.time()))
    if select.select([ksw], [], [], 0)[0]: got += os.read(ksw, 65536)
    if select.select([c], [], [], 0)[0]: back += c.recv(65536)
got += readall(ksw, .5); L = (back.decode() + '\n'.join(lines(c)) + '\n').split('\n')
L = [x for x in L if x]
assert got == rest, ('rest differs', len(got), len(rest)); assert L == raws, ('raw differs', len(L), len(raws))
# A half message goes on after a moment; a broken check goes on too; F2 inside noise doesn't swallow what follows.
bad = bytearray(msg(0xA1, [0x1D] + [1] * 12)); bad[-1] ^= 1; os.write(m, bytes(bad)); ok = msg(0x1C, [1]); os.write(m, ok); assert readall(ksw, .7) == bytes(bad) + ok
os.write(m, b'\xf2\x00\xa1'); assert readall(ksw, .8) == b'\xf2\x00\xa1'
# Buttons to the controller pass as they are.
os.write(ksw, msg(0x68, [8, 0]) * 50); assert readall(m, .4) == msg(0x68, [8, 0]) * 50
p.send_signal(signal.SIGTERM); assert readall(m, .8) == msg(0x70, [0x0F, 0]), 'asks to stop'; p.wait(5); e = p.stderr.read(); assert 'port given back (worker ended with 0)' in e, e
# Reverse: the camera's message goes on, raw stops at once and comes back 5 s after the camera went off; asked again when unheard.
ON, OFF = msg(0x70, [0x0F, 1, 0]), msg(0x70, [0x0F, 0]); RAW = msg(0xA1, [0x1D, 0, 0, 3, 0x4A, 0, 0, 1, 7])
m, ksw, c, p = run('-r'); assert readall(m, .3) == ON
os.write(m, RAW + msg(0x11, [3, 1])); assert readall(m, .3) == OFF and readall(ksw, .1) == msg(0x11, [3, 1])
end = time.time() + 1.0; back = b''
while time.time() < end: os.write(m, RAW); back += readall(m, .1)
assert back == OFF, ('still raw: asked once more', back)
assert readall(m, 3) == b'', 'camera on: nothing asked'
os.write(m, msg(0x11, [5, 1]) + msg(0x11, [3, 0])); assert readall(m, 2) == b'', 'not at once'
os.write(m, msg(0x11, [3, 1])); assert readall(m, 5) == b'', 'into reverse again: stays off'
os.write(m, msg(0x11, [3, 0])); t = time.time(); assert readall(m, 4.6) == b''; assert readall(m, .8) == ON, 'raw again'
end = time.time() + 1.5
while time.time() < end: os.write(m, RAW); assert readall(m, .1) == b''
# The end of reverse never comes, but the car drives off: raw messages come back by themselves, and only for real speed.
SP = lambda v: msg(0xA1, [0x19, 0, 0, 0, 0, 0, 0, v >> 8, v & 255, 0, 0, 0, 0, 0, 0])
os.write(m, msg(0x11, [3, 1])); assert readall(m, .3) == OFF
os.write(m, SP(8) * 9 + SP(25) * 3 + SP(5)); assert readall(m, 5.5) == b'', 'slow: still reversing'
os.write(m, SP(25) * 4); assert readall(m, 4.6) == b''; assert readall(m, .8) == ON, 'raw again after a stuck camera'
end = time.time() + 1.5
while time.time() < end: os.write(m, RAW); readall(m, .1)
p.send_signal(signal.SIGTERM); assert readall(m, .5) == OFF; p.wait(6)
# The time limit, and a killed worker.
m, ksw, c, p = run('-t', '1'); p.wait(4); assert 'ended with 0' in p.stderr.read()
m, ksw, c, p = run(); kid = int(open(f'/proc/{p.pid}/task/{p.pid}/children').read()); os.kill(kid, 9); p.wait(3); assert 'killed by 9' in p.stderr.read()
print('RELAY GOOD:', len(raws), 'raw,', len(rest), 'other bytes')
