"""Image generation with Gemini (GEMINI_API_KEY): reads the newest sekkati/ai-review/img/req-N.md.
Each '## ' section = one image prompt. Reference images: lines 'REF: path'. Writes img/out-N-K.png and img/log-N.txt."""
import base64, glob, json, os, re, sys, time, urllib.request, urllib.error
KEY = os.environ["GEMINI_API_KEY"]
URL = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent"
MODELS = ["gemini-2.5-flash-image", "gemini-3-pro-image-preview", "gemini-2.0-flash-preview-image-generation"]
reqs = sorted(glob.glob("sekkati/ai-review/img/req-*.md"), key=lambda p: int(re.findall(r"\d+", p)[-1]))
req = reqs[-1]; n = int(re.findall(r"\d+", req)[-1]); txt = open(req, encoding="utf-8").read()
refs = re.findall(r"^REF:\s*(\S+)", txt, re.M)
common = re.split(r"^## ", txt, flags=re.M)[0]
secs = re.split(r"^## ", txt, flags=re.M)[1:]
log = []
def ref_parts():
    out = []
    for p in refs:
        mt = "image/png" if p.endswith(".png") else "image/jpeg"
        out += [{"text": "Style reference image:"}, {"inline_data": {"mime_type": mt, "data": base64.b64encode(open(p, "rb").read()).decode()}}]
    return out
for k, sec in enumerate(secs, 1):
    out = "sekkati/ai-review/img/out-%d-%d.png" % (n, k)
    if os.path.exists(out): continue
    parts = ref_parts() + [{"text": common.strip() + "\n\n" + sec.strip()}]
    body = json.dumps({"contents": [{"role": "user", "parts": parts}], "generationConfig": {"responseModalities": ["TEXT", "IMAGE"]}}).encode()
    done = False
    for model in MODELS:
        for attempt in range(2):
            try:
                r = urllib.request.urlopen(urllib.request.Request(URL % model, data=body, method="POST", headers={"Content-Type": "application/json", "x-goog-api-key": KEY}), timeout=300)
                d = json.load(r)
                for p in d["candidates"][0]["content"]["parts"]:
                    b = p.get("inline_data") or p.get("inlineData")
                    if b: open(out, "wb").write(base64.b64decode(b["data"])); done = True; break
                log.append("%d %s %s" % (k, model, "OK" if done else "no image: " + str(d)[:300]))
            except urllib.error.HTTPError as e:
                log.append("%d %s HTTP %s %s" % (k, model, e.code, e.read()[:300]))
            except Exception as e:
                log.append("%d %s %s" % (k, model, e))
            print(log[-1])
            if done or "429" not in log[-1]: break
            time.sleep(40)
        if done: break
open("sekkati/ai-review/img/log-%d.txt" % n, "w").write("\n".join(log) + "\n")
