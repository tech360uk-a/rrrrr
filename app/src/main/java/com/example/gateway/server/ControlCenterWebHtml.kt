package com.example.gateway.server

/**
 * Serves the private, zero-CDN Multi-Company Control Center Web App directly from
 * the Android phone's embedded LocalHttpGatewayServer (compatible with https-portal TLS proxy).
 * Zero secrets are embedded in HTML; all data endpoints enforce x-api-key authentication.
 */
object ControlCenterWebHtml {

    fun buildPage(): String = """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>ALO Multi-Company Control Center • AloRE Engine</title>
<style>
  :root {
    --bg:#0b1018; --card:#121a26; --line:#243247; --txt:#e2e8f0;
    --muted:#94a3b8; --cyan:#22d3ee; --green:#10b981; --amber:#f59e0b; --red:#f43f5e;
  }
  * { box-sizing:border-box; }
  body { margin:0; font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif; background:var(--bg); color:var(--txt); }
  header { padding:16px 20px; border-bottom:1px solid var(--line); display:flex; flex-wrap:wrap; gap:12px; align-items:center; justify-content:space-between; background:#0e1520; }
  .brand { font-weight:700; font-size:18px; letter-spacing:0.3px; }
  .pill { font-size:11px; padding:4px 9px; border-radius:999px; background:rgba(16,185,129,.15); color:var(--green); border:1px solid rgba(16,185,129,.4); font-weight:600; }
  main { max-width:1180px; margin:0 auto; padding:18px; display:grid; gap:16px; }
  .authbar, .grid { display:grid; gap:14px; }
  .grid { grid-template-columns:repeat(auto-fit,minmax(320px,1fr)); }
  .kpis { display:grid; grid-template-columns:repeat(auto-fit,minmax(160px,1fr)); gap:10px; }
  .card { background:var(--card); border:1px solid var(--line); border-radius:12px; padding:16px; }
  h2 { margin:0 0 10px 0; font-size:15px; color:var(--cyan); }
  label { display:block; font-size:12px; color:var(--muted); margin:8px 0 4px; }
  input, select, textarea { width:100%; padding:10px; border-radius:8px; border:1px solid var(--line); background:#0b1018; color:var(--txt); font:inherit; }
  button { margin-top:10px; padding:10px 14px; border-radius:8px; border:none; background:var(--cyan); color:#041019; font-weight:700; cursor:pointer; }
  button.secondary { background:#1e293b; color:var(--txt); border:1px solid var(--line); }
  .row { display:flex; gap:8px; flex-wrap:wrap; align-items:center; }
  .mono { font-family:ui-monospace,SFMono-Regular,Menlo,monospace; font-size:12px; }
  pre { background:#080c12; border:1px solid var(--line); border-radius:8px; padding:10px; overflow:auto; max-height:220px; font-size:12px; white-space:pre-wrap; }
  .kpi-val { font-size:24px; font-weight:700; color:var(--txt); }
  .kpi-lbl { font-size:12px; color:var(--muted); }
  .err { color:var(--red); }
  .ok { color:var(--green); }
</style>
</head>
<body>
<header>
  <div>
    <div class="brand">ALO Control Center <span class="pill">AloRE Engine • $0 Private Mode</span></div>
    <div class="mono" style="color:var(--muted)">Multi-Company OTP (WhatsApp &rarr; Android SIM &rarr; Gmail), AI Gateways &amp; Coding Agents</div>
  </div>
  <div class="row" style="min-width:280px">
    <select id="companySelect" aria-label="Company Scope" style="width:auto;min-width:170px">
      <option value="ALL">ALL COMPANIES</option>
      <option value="ALO_EDUCATION">ALO_EDUCATION</option>
      <option value="ALO_ENGLISH">ALO_ENGLISH</option>
      <option value="ALO_LEARN">ALO_LEARN</option>
      <option value="ALO_MARKETING">ALO_MARKETING</option>
      <option value="ALO_AI">ALO_AI</option>
    </select>
    <button class="secondary" style="margin-top:0" onclick="loadSummary()">Refresh</button>
  </div>
</header>

<main>
  <section class="card">
    <h2>Private Node Authentication (Zero Public Access)</h2>
    <div class="row">
      <input id="apiKeyInput" type="password" placeholder="Paste private x-api-key (Master or Project key)" style="flex:1;min-width:220px" />
      <button style="margin-top:0" onclick="connectKey()">Unlock Control Center</button>
    </div>
    <div id="authStatus" class="mono" style="margin-top:8px;color:var(--amber)">Locked — enter your private x-api-key to load multi-company telemetry.</div>
  </section>

  <section class="kpis">
    <div class="card"><div class="kpi-val" id="kProjects">-</div><div class="kpi-lbl">Bound Companies / Projects</div></div>
    <div class="card"><div class="kpi-val" id="kChannels">-</div><div class="kpi-lbl">WA / SIM / Gmail Lines</div></div>
    <div class="card"><div class="kpi-val" id="kAi">-</div><div class="kpi-lbl">Free AI &amp; Coding Agents</div></div>
    <div class="card"><div class="kpi-val" id="kBlueprints">-</div><div class="kpi-lbl">AloRE Blueprints</div></div>
    <div class="card"><div class="kpi-val" id="kQueue">-</div><div class="kpi-lbl">Pending SMS Queue</div></div>
  </section>

  <section class="grid">
    <div class="card">
      <h2>1. Free Student OTP Router ($0 Waterfall)</h2>
      <label>Student Phone (E.164)</label>
      <input id="otpPhone" placeholder="+8801711000000" />
      <label>Student Email Fallback (optional)</label>
      <input id="otpEmail" placeholder="student@aloeducation.com" />
      <div class="row">
        <button onclick="sendFreeOtp()">Send Free OTP (WA &rarr; SIM &rarr; Mail)</button>
      </div>
      <label>Verify OTP Code</label>
      <div class="row">
        <input id="otpCode" placeholder="6-digit code" style="flex:1" />
        <button class="secondary" style="margin-top:0" onclick="verifyOtp()">Verify</button>
      </div>
      <pre id="otpOutput">Awaiting dispatch...</pre>
    </div>

    <div class="card">
      <h2>2. AloRE Engine — Open-Source Protocol Adapter</h2>
      <label>Open-Source Repo / API URL (OpenSMS, https-portal, Android SMS Gateway)</label>
      <input id="reUrl" value="https://github.com/capcom6/android-sms-gateway.git" />
      <button onclick="runAloRe()">Inspect &amp; Generate Rebranded Blueprint</button>
      <pre id="reOutput">Ready to inspect open-source gateway contracts...</pre>
    </div>

    <div class="card">
      <h2>3. Free AI Model Gateway &amp; Coding Agent</h2>
      <label>Target Connected Gateway</label>
      <select id="aiGatewaySelect"><option value="">Auto (First Active Free Gateway)</option></select>
      <label>Prompt / Coding Agent Task</label>
      <textarea id="aiPrompt" rows="3" placeholder="Generate a PHP webhook handler for /v1/otp/send..."></textarea>
      <button onclick="runAiPrompt()">Run via Free AI / Agent</button>
      <pre id="aiOutput">Select or register a free AI model gateway (Ollama, Groq, OpenRouter) in the Android app...</pre>
    </div>
  </section>
</main>

<script>
const storeKey = "alo_cc_x_api_key";
const el = (id) => document.getElementById(id);
el("apiKeyInput").value = sessionStorage.getItem(storeKey) || "";

function getHeaders() {
  return { "Content-Type": "application/json", "x-api-key": el("apiKeyInput").value.trim() };
}

function connectKey() {
  sessionStorage.setItem(storeKey, el("apiKeyInput").value.trim());
  loadSummary();
}

async function api(path, method="GET", body=null) {
  const opts = { method, headers: getHeaders() };
  if (body) opts.body = JSON.stringify(body);
  const res = await fetch(path, opts);
  const data = await res.json();
  return { ok: res.ok, status: res.status, data };
}

async function loadSummary() {
  const company = encodeURIComponent(el("companySelect").value);
  const res = await api("/v1/control-center/summary?companyCode=" + company);
  if (!res.ok) {
    el("authStatus").textContent = "Unauthorized (" + res.status + "): " + (res.data.error || "Check x-api-key");
    el("authStatus").className = "mono err";
    return;
  }
  const d = res.data;
  el("authStatus").textContent = "Authenticated • Scope: " + (d.scope || "PRIVATE") + " • Device: " + (d.deviceId || "node");
  el("authStatus").className = "mono ok";
  el("kProjects").textContent = d.counts.projects;
  el("kChannels").textContent = d.counts.senderChannels;
  el("kAi").textContent = d.counts.aiGateways;
  el("kBlueprints").textContent = d.counts.blueprints;
  el("kQueue").textContent = d.counts.queueDepth;

  const sel = el("aiGatewaySelect");
  sel.innerHTML = '<option value="">Auto (First Active Free Gateway)</option>';
  (d.aiGateways || []).forEach(g => {
    const opt = document.createElement("option");
    opt.value = g.id;
    opt.textContent = g.name + " [" + g.modelId + "]";
    sel.appendChild(opt);
  });
}

async function sendFreeOtp() {
  const res = await api("/v1/otp/send", "POST", {
    companyCode: el("companySelect").value === "ALL" ? "ALO_EDUCATION" : el("companySelect").value,
    phone: el("otpPhone").value.trim(),
    email: el("otpEmail").value.trim(),
    preferWhatsApp: true
  });
  el("otpOutput").textContent = JSON.stringify(res.data, null, 2);
}

async function verifyOtp() {
  const recipient = el("otpPhone").value.trim() || el("otpEmail").value.trim();
  const res = await api("/v1/otp/verify", "POST", { recipient, code: el("otpCode").value.trim() });
  el("otpOutput").textContent = JSON.stringify(res.data, null, 2);
}

async function runAloRe() {
  const res = await api("/v1/alore/analyze", "POST", {
    companyCode: el("companySelect").value,
    sourceUrl: el("reUrl").value.trim()
  });
  el("reOutput").textContent = JSON.stringify(res.data, null, 2);
}

async function runAiPrompt() {
  const res = await api("/v1/ai/prompt", "POST", {
    gatewayId: el("aiGatewaySelect").value,
    companyCode: el("companySelect").value,
    prompt: el("aiPrompt").value.trim()
  });
  el("aiOutput").textContent = res.data.reply || JSON.stringify(res.data, null, 2);
}

if (el("apiKeyInput").value) loadSummary();
</script>
</body>
</html>
""".trimIndent()
}
