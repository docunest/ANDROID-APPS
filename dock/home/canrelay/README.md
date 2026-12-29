# canrelay: raw car messages without KSW's delay

KSW's service (`com.wits.pms`) reads the controller's port one message at a time and, after each, turns its whole status into JSON and
sends it round (`KswMcuListener` → `SystemStatusControl.handle()`): about 20 ms, 50 messages/s. The car sends about 430/s, so KSW's raw
recorder falls behind and holds up speed, doors and keys. `canrelay` opens the port itself, puts a stand-in (pty, bind mount) in its
place, restarts the service so it opens that, and passes on everything both ways except raw messages (`A1 1D`), which go to Car home.

- Undone by itself: time limit, stop signal, killed worker, killed parent; a power cut undoes everything.
- It asks for raw messages with the same command as KSW's own switch (`70: 0F-01-00`, stop `0F-00`) and sends nothing else of its own.
- In reverse (camera message `11 0x-01`) it stops the raw messages and asks for them again 5 s after the camera went off.
- Not proven yet: that the controller itself sends faster than 50/s. If it doesn't, only an adapter on the car's wires helps.
- Tests: `gcc -O2 -fsanitize=address,undefined -o /tmp/canrelay canrelay.c`, `python3 -I test.py /tmp/canrelay`, as root `python3 -I swap-test.py /tmp/canrelay`.
- On the car: Tests page → "Raw car data without delay" (parked, handbrake on).
