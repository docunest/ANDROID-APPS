#!/usr/bin/env python3
"""Lithuanian prompts (Azure). Usage: make-voice.py <game dir>
Reads .tools/voice.json {"file-name": "tekstas"}; makes audio/<file-name>.mp3 for new or changed lines.
A leading @ means the patient's voice (Leonas); everything else is Ona, like the other games."""
import json, os, subprocess, sys, hashlib, tempfile, time
from concurrent.futures import ThreadPoolExecutor
from xml.sax.saxutils import escape
d = sys.argv[1]
lines = json.load(open(os.path.join(d, '.tools/voice.json')))
os.makedirs(os.path.join(d, 'audio'), exist_ok=True)
stamp_p = os.path.join(d, '.tools/voice.done.json')
done = json.load(open(stamp_p)) if os.path.exists(stamp_p) else {}
URL = 'https://swedencentral.tts.speech.microsoft.com/cognitiveservices/v1'
def make(item):
    name, text = item
    out = os.path.join(d, 'audio', name + '.mp3')
    h = hashlib.sha1(text.encode()).hexdigest()[:10]
    if done.get(name) == h and os.path.exists(out): return 0
    voice, extra = ('lt-LT-OnaNeural', 'rate="-4%"')
    if text[0] == '@': text = text[1:]; voice, extra = 'lt-LT-LeonasNeural', 'rate="-2%" pitch="+8%"'
    ssml = (f'<speak version="1.0" xml:lang="lt-LT"><voice name="{voice}"><prosody {extra}>{escape(text)}</prosody></voice></speak>')
    tmp = tempfile.mktemp(suffix='.mp3')
    for i in range(6):
        r = subprocess.run(['curl', '-s', '-o', tmp, '-w', '%{http_code}', '-X', 'POST', URL,
            '-H', 'Content-Type: application/ssml+xml', '-H', 'X-Microsoft-OutputFormat: audio-24khz-96kbitrate-mono-mp3',
            '-H', 'Ocp-Apim-Subscription-Key: injected-by-proxy', '--data-binary', ssml], capture_output=True, text=True)
        if r.stdout == '200': break
        time.sleep(2 * (i + 1))
    else: raise SystemExit('TTS failed for ' + name + ': ' + r.stdout)
    subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', tmp, '-af',
        'silenceremove=start_periods=1:start_threshold=-45dB,areverse,silenceremove=start_periods=1:start_threshold=-45dB,areverse,loudnorm=I=-16:TP=-1.5',
        '-ac', '1', '-ar', '22050', '-c:a', 'libmp3lame', '-abr', '1', '-b:a', '19k', '-map_metadata', '-1', '-write_xing', '0', '-id3v2_version', '0', out], check=True)
    os.remove(tmp); done[name] = h
    return 1
with ThreadPoolExecutor(4) as ex: n = sum(ex.map(make, lines.items()))
json.dump(done, open(stamp_p, 'w'), indent=0, sort_keys=True)
print(f'{n} new clips, {len(lines)} total')
