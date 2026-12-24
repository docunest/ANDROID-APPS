import json,sys,urllib.request,time
def ask(sys_,user,mt=6000):
    b=json.dumps({"model":"deepseek-flash","messages":[{"role":"system","content":sys_},{"role":"user","content":user}],"response_format":{"type":"json_object"},"max_tokens":mt,"thinking":{"type":"disabled"}}).encode()
    for t in range(3):
        try:
            r=json.load(urllib.request.urlopen(urllib.request.Request("https://api.deepseek.com/chat/completions",b,{"content-type":"application/json","authorization":"Bearer x"}),timeout=50)); return json.loads(r["choices"][0]["message"]["content"]),r["usage"]
        except Exception as e: err=e; time.sleep(1)
    return None,str(err)
