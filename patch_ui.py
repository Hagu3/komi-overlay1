from pathlib import Path
import re

p = Path("app/src/main/assets/index.html")
html = p.read_text(encoding="utf-8")
html = re.sub(r'(?:file:///android_asset/)?(?:\./|/)?(?:static|images|assets)/([^"\'\s)]+\.(?:png|jpg|jpeg|webp|gif))', r'\1', html)

js = """<script>
(()=>{const K="komi_friend_gemini_key";const fix=()=>{document.querySelectorAll("img").forEach(i=>{if(!i.src||i.naturalWidth===0)i.src="shy.png";});
if(document.getElementById("kKeyBox"))return;const d=[...document.querySelectorAll("div,section,aside")].find(e=>/Voice:.*Float:.*Free Will:/s.test(e.textContent||"")&&e.offsetHeight>80);
const b=document.createElement("div");b.id="kKeyBox";b.style="margin:8px 0;padding:8px;border:1px solid #334155;border-radius:8px;background:#141821;display:flex;gap:6px;";
b.innerHTML='<input id="kKeyIn" type="password" placeholder="Gemini API key" style="flex:1;padding:6px;background:#0f1117;color:#fff;border:1px solid #334155;border-radius:6px;"><button id="kKeySave" type="button" style="padding:6px 10px;background:#3b82f6;color:#fff;border:0;border-radius:6px;">Save</button>';
(d||document.body).appendChild(b);const inp=b.querySelector("#kKeyIn");inp.value=localStorage.getItem(K)||"";
b.querySelector("#kKeySave").onclick=()=>{localStorage.setItem(K,inp.value.trim());alert("Saved");};};
addEventListener("DOMContentLoaded",fix);setInterval(fix,1000);})();
</script>"""

if "kKeyBox" not in html:
    html = html.replace("</body>", js + "\n</body>", 1)
p.write_text(html, encoding="utf-8")
print("Patched")
