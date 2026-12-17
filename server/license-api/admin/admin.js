import {
  effectiveLicenseStatus, filterLicenses, sortLicenses, summarizeLicenses, validateIssueInput, licenseEntitlementLabel
} from "./admin-model.mjs";

let adminSession = false;
let licenseItems = [];
let applicationItems = [];
let eventItems = [];
let customerItems = [];
let supportItems = [];
let loading = false;
const $ = id => document.getElementById(id);

function setStatus(message, kind = "neutral") {
  $("status").textContent = message;
  $("statusDot").className = "status-dot" + (kind === "ok" ? " ok" : kind === "error" ? " error" : "");
}

function dateLabel(value) {
  if (value == null) return "영구";
  const date = new Date(value);
  return Number.isFinite(date.getTime()) ? date.toLocaleString() : "정보 없음";
}

async function api(path, options = {}) {
  const response = await fetch(path, {
    ...options,
    credentials: "same-origin",
    headers: {
      ...(options.headers || {}),
      "content-type": "application/json",
      
    },
    cache: "no-store"
  });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(data.error || `HTTP ${response.status}`);
  return data;
}

function setBusy(value) {
  loading = value;
  for (const id of ["connect", "sendCode", "issue", "refresh", "disconnect"]) $(id).disabled = value;
}

function renderSummary() {
  const summary = summarizeLicenses(licenseItems);
  $("statTotal").textContent = summary.total.toLocaleString();
  $("statActive").textContent = summary.active.toLocaleString();
  $("statExpired").textContent = summary.expired.toLocaleString();
  $("statRevoked").textContent = summary.revoked.toLocaleString();
}

function statusLabel(status) {
  return status === "active" ? "사용 가능" : status === "expired" ? "만료" : "정지";
}

function createButton(label, className, onClick) {
  const button = document.createElement("button");
  button.type = "button";
  button.className = className;
  button.textContent = label;
  button.addEventListener("click", onClick);
  return button;
}

async function loadActivations(license, root) {
  root.replaceChildren();
  const loadingText = document.createElement("p");
  loadingText.className = "muted";
  loadingText.textContent = "기기 등록 정보를 불러오는 중...";
  root.append(loadingText);
  try {
    const data = await api(`/v1/admin/licenses/${encodeURIComponent(license.id)}/activations`);
    renderActivations(license, root, data.activations || []);
  } catch (error) {
    root.replaceChildren();
    const message = document.createElement("p");
    message.className = "muted";
    message.textContent = error.message;
    root.append(message);
  }
}

function renderActivations(license, root, items) {
  root.replaceChildren();
  const heading = document.createElement("strong");
  heading.textContent = "등록 기기";
  root.append(heading);
  if (!items.length) {
    const empty = document.createElement("p");
    empty.className = "muted";
    empty.textContent = "등록된 기기가 없습니다.";
    root.append(empty);
    return;
  }
  for (const item of items) {
    const row = document.createElement("div");
    row.className = "device-row";
    const info = document.createElement("div");
    info.className = "device-info";
    const title = document.createElement("strong");
    title.textContent = `기기 ····${item.device_hint || "--------"} · ${item.deactivated_at ? "해제됨" : "활성"}`;
    const detail = document.createElement("div");
    detail.className = "muted";
    detail.textContent = `앱 버전: ${item.app_version || "-"} · 최근 확인: ${dateLabel(item.last_seen_at)}`;
    info.append(title, detail);
    row.append(info);
    if (!item.deactivated_at) {
      const button = createButton("기기 해제", "danger", async () => {
        if (!confirm("이 기기만 라이선스에서 해제할까요? 다른 등록 기기와 라이선스는 유지됩니다.")) return;
        button.disabled = true;
        const succeeded = await mutateAndReload(
          () => api(
            `/v1/admin/licenses/${encodeURIComponent(license.id)}/activations/${encodeURIComponent(item.id)}/deactivate`,
            { method: "POST", body: "{}" }
          ),
          "선택한 기기의 등록을 해제했습니다."
        );
        if (!succeeded) button.disabled = false;
      });
      row.append(button);
    }
    root.append(row);
  }
}

function renderLicenseApplications() {
  const root = $("applications");
  root.replaceChildren();
  if (!applicationItems.length) {
    const empty = document.createElement("div"); empty.className = "empty";
    empty.textContent = "접수된 PRO 라이선스 신청이 없습니다."; root.append(empty); return;
  }
  for (const item of applicationItems) {
    const card = document.createElement("article"); card.className = "license-card";
    const top = document.createElement("div"); top.className = "license-top";
    const name = document.createElement("strong"); name.textContent = item.customer_name + " · " + item.customer_email;
    const pill = document.createElement("span"); pill.className = "pill " + (item.status === "pending" ? "active" : item.status);
    pill.textContent = item.status === "pending" ? "승인 대기" : item.status === "approved" ? "승인 완료" : "거절";
    top.append(name, pill);
    const meta = document.createElement("p"); meta.className = "muted";
    meta.textContent = "신청: " + dateLabel(item.created_at) + (item.order_ref ? " · 주문번호: " + item.order_ref : "");
    const note = document.createElement("p"); note.style.whiteSpace = "pre-wrap";
    note.textContent = item.request_note || "추가 요청 사항 없음";
    card.append(top, meta, note);
    if (item.admin_note) {
      const oldNote = document.createElement("p"); oldNote.className = "notice";
      oldNote.textContent = "관리자 메모: " + item.admin_note; card.append(oldNote);
    }
    if (item.status === "pending") {
      const controls = document.createElement("div"); controls.className = "issue-grid";
      const planLabel = document.createElement("label"); planLabel.className = "field"; planLabel.textContent = "승인 기간";
      const plan = document.createElement("select");
      for (const [value,label] of [["monthly_30d","월간 · 30일"],["quarterly_90d","분기 · 90일"],["annual_365d","연간 · 365일"],["short_7d","단기 · 7일"],["lifetime","영구 · 만료 없음"]]) {
        const option = document.createElement("option"); option.value = value; option.textContent = label; plan.append(option);
      }
      plan.value = "annual_365d"; planLabel.append(plan);
      const devicesLabel = document.createElement("label"); devicesLabel.className = "field"; devicesLabel.textContent = "최대 기기 수";
      const devices = document.createElement("input"); devices.type = "number"; devices.min = "1"; devices.max = "20"; devices.step = "1"; devices.value = "1";
      devicesLabel.append(devices); controls.append(planLabel, devicesLabel);
      const adminNote = document.createElement("textarea"); adminNote.rows = 2; adminNote.maxLength = 1000; adminNote.placeholder = "관리자 메모 (선택)";
      adminNote.style.cssText = "width:100%;margin:8px 0;padding:12px;border-radius:10px;background:#0b1424;color:#f1f6ff;border:1px solid #344765;resize:vertical";
      const actions = document.createElement("div"); actions.className = "actions";
      const approve = createButton("승인 및 PRO 키 발급", "", async () => {
        const count = Number(devices.value);
        if (!Number.isInteger(count) || count < 1 || count > 20) { setStatus("최대 기기 수는 1~20대로 입력하세요.", "error"); return; }
        approve.disabled = true;
        try {
          await api("/v1/admin/licenses/applications/" + encodeURIComponent(item.id) + "/approve", {
            method: "POST", body: JSON.stringify({ planCode: plan.value, maxDevices: count, adminNote: adminNote.value.trim() })
          });
          await load(); setStatus("신청 승인 및 PRO 키 발급 완료. 신청자는 앱에서 신청 상태 확인을 눌러 발급 키를 불러올 수 있습니다.", "ok");
        } catch (error) { setStatus(error.message, "error"); approve.disabled = false; }
      });
      const reject = createButton("거절", "danger", async () => {
        if (!confirm("이 PRO 라이선스 신청을 거절하시겠습니까?")) return;
        reject.disabled = true;
        try {
          await api("/v1/admin/licenses/applications/" + encodeURIComponent(item.id) + "/reject", {
            method: "POST", body: JSON.stringify({ adminNote: adminNote.value.trim() })
          });
          await load(); setStatus("라이선스 신청을 거절했습니다.", "ok");
        } catch (error) { setStatus(error.message, "error"); reject.disabled = false; }
      });
      actions.append(approve, reject); card.append(controls, adminNote, actions);
    }
    root.append(card);
  }
}

function renderLicenses() {
  const root = $("licenses");
  root.replaceChildren();
  const filtered = sortLicenses(
    filterLicenses(licenseItems, $("search").value, $("statusFilter").value),
    $("sortOrder").value
  );
  if (!filtered.length) {
    const empty = document.createElement("div");
    empty.className = "empty";
    empty.textContent = licenseItems.length ? "검색 조건에 맞는 라이선스가 없습니다." : "발급된 라이선스가 없습니다.";
    root.append(empty);
    return;
  }
  for (const item of filtered) {
    const status = effectiveLicenseStatus(item);
    const card = document.createElement("article");
    card.className = "license-card";
    const top = document.createElement("div");
    top.className = "license-top";
    const ref = document.createElement("div");
    ref.className = "license-ref";
    ref.textContent = item.license_ref || item.id;
    const pill = document.createElement("span");
    pill.className = `pill ${status}`;
    pill.textContent = statusLabel(status);
    top.append(ref, pill);

    const meta = document.createElement("div");
    meta.className = "license-meta";
    const entitlement = document.createElement("span");
    entitlement.textContent = `라이선스 등급: ${licenseEntitlementLabel(item.entitlement)}`;
    const expiry = document.createElement("span");
    expiry.textContent = `만료: ${item.expires_at == null ? "영구" : dateLabel(item.expires_at)}`;
    const devices = document.createElement("span");
    devices.textContent = `활성 기기: ${Number(item.active_devices) || 0}/${Number(item.max_devices) || 1}`;
    const created = document.createElement("span");
    created.textContent = `발급: ${dateLabel(item.created_at)}`;
    const customer = document.createElement("span");
    customer.textContent = item.customer_name
      ? `고객: ${item.customer_name} · ${item.customer_email || "이메일 미등록"}`
      : `고객 이메일: ${item.customer_email || "미등록"}`;
    const delivery = document.createElement("span");
    const deliveryLabel = item.email_delivery_status === "sent" ? "전송 완료"
      : item.email_delivery_status === "failed" ? "전송 실패" : "미전송";
    delivery.textContent = `발급 이메일: ${deliveryLabel}${item.email_last_sent_at ? " · " + dateLabel(item.email_last_sent_at) : ""}`;
    meta.append(entitlement, expiry, devices, created, customer, delivery);

    const actions = document.createElement("div");
    actions.className = "actions";
    const devicePanel = document.createElement("div");
    devicePanel.className = "device-list";
    devicePanel.hidden = true;
    const deviceButton = createButton("기기 관리", "secondary", async () => {
      devicePanel.hidden = !devicePanel.hidden;
      if (!devicePanel.hidden) await loadActivations(item, devicePanel);
    });
    actions.append(deviceButton);
    if (status !== "revoked" && item.expires_at != null) {
      const extendButton = createButton("기간 연장", "secondary", async () => {
        const raw = prompt("연장할 기간을 일 단위로 입력하세요. (1~36500일)", "30");
        if (raw === null) return;
        const days = Number(raw.trim());
        if (!Number.isInteger(days) || days < 1 || days > 36500) { setStatus("연장 기간은 1~36500일의 정수여야 합니다.", "error"); return; }
        if (!confirm(String(days) + "일 연장할까요? 만료된 라이선스는 오늘부터 연장됩니다.")) return;
        extendButton.disabled = true;
        const succeeded = await mutateAndReload(() => api("/v1/admin/licenses/" + encodeURIComponent(item.id) + "/extend", {
          method: "POST", body: JSON.stringify({ validDays: days })
        }), "라이선스를 " + days + "일 연장했습니다.");
        if (!succeeded) extendButton.disabled = false;
      });
      actions.append(extendButton);
    }

    const keyPanel = document.createElement("div");
    keyPanel.className = "device-list";
    keyPanel.hidden = true;
    if (item.key_available) {
      const keyButton = createButton("발급 키 보기", "secondary", async () => {
        if (!keyPanel.hidden) {
          keyPanel.hidden = true;
          return;
        }
        keyPanel.hidden = false;
        keyPanel.textContent = "암호화된 발급 키를 안전하게 불러오는 중...";
        keyButton.disabled = true;
        try {
          const result = await api(`/v1/admin/licenses/${encodeURIComponent(item.id)}/key`);
          keyPanel.replaceChildren();
          const label = document.createElement("strong");
          label.textContent = "발급 키 · 관리자 조회 기록이 저장됩니다.";
          const value = document.createElement("code");
          value.textContent = result.licenseKey;
          value.style.cssText = "display:block;overflow-wrap:anywhere;white-space:pre-wrap;padding:12px;margin:8px 0;border-radius:10px;background:#0b1424;color:#f1f6ff;border:1px solid #344765";
          const copyButton = createButton("키 복사", "secondary", async () => {
            try {
              await navigator.clipboard.writeText(result.licenseKey);
              setStatus("발급 키를 클립보드에 복사했습니다.", "ok");
            } catch {
              setStatus("클립보드 접근이 차단되었습니다. 보안 연결과 브라우저 권한을 확인하세요.", "error");
            }
          });
          const hideButton = createButton("키 숨기기", "secondary", () => { keyPanel.hidden = true; });
          keyPanel.append(label, value, copyButton, hideButton);
        } catch (error) {
          keyPanel.textContent = error.message;
          setStatus(error.message, "error");
        } finally {
          keyButton.disabled = false;
        }
      });
      actions.append(keyButton);
    }

    if (item.key_available && item.customer_email) {
      const resendButton = createButton(
        item.email_delivery_status === "sent" ? "발급 이메일 재전송" : "발급 이메일 보내기",
        "secondary",
        async () => {
          if (!confirm(`${item.customer_email} 주소로 이 라이선스 키를 이메일 전송할까요?`)) return;
          resendButton.disabled = true;
          try {
            const result = await api(`/v1/admin/licenses/${encodeURIComponent(item.id)}/email`, {
              method: "POST", body: "{}"
            });
            await load();
            if (result.emailSent) {
              setStatus(`발급 이메일 전송 완료: ${result.recipient}`, "ok");
            } else {
              setStatus(`발급 이메일 전송 실패: ${result.emailDeliveryError || "delivery_failed"}`, "error");
            }
          } catch (error) {
            setStatus(error.message, "error");
            resendButton.disabled = false;
          }
        }
      );
      actions.append(resendButton);
    }

    if (status === "active") {
      const revokeButton = createButton("라이선스 정지", "danger", async () => {
        if (!confirm("이 라이선스를 정지하고 활성 기기를 모두 해제할까요?")) return;
        revokeButton.disabled = true;
        const succeeded = await mutateAndReload(
          () => api(`/v1/admin/licenses/${encodeURIComponent(item.id)}/revoke`, { method: "POST", body: "{}" }),
          "라이선스를 정지했습니다."
        );
        if (!succeeded) revokeButton.disabled = false;
      });
      actions.append(revokeButton);
    }
    card.append(top, meta, actions, keyPanel, devicePanel);
    root.append(card);
  }
}

function renderCustomers() {
  const root = $("customers");
  root.replaceChildren();
  const needle = $("customerSearch").value.trim().toLowerCase();
  const items = customerItems.filter(item => !needle || item.name.toLowerCase().includes(needle) || item.email.toLowerCase().includes(needle));
  if (!items.length) {
    const empty = document.createElement("div");
    empty.className = "empty";
    empty.textContent = customerItems.length ? "검색 결과가 없습니다." : "등록된 고객이 없습니다. 고객 정보를 입력해 라이선스를 발급하면 여기에 표시됩니다.";
    root.append(empty);
    return;
  }
  for (const item of items) {
    const card = document.createElement("article");
    card.className = "license-card";
    const top = document.createElement("div");
    top.className = "license-top";
    const name = document.createElement("strong");
    name.textContent = item.name;
    const count = document.createElement("span");
    count.className = "pill active";
    count.textContent = `라이선스 ${Number(item.license_count) || 0}건`;
    top.append(name, count);
    const meta = document.createElement("div");
    meta.className = "license-meta";
    const email = document.createElement("span");
    email.textContent = item.email;
    const active = document.createElement("span");
    active.textContent = `사용 가능 ${Number(item.active_licenses) || 0}건`;
    const last = document.createElement("span");
    last.textContent = `최근 발급: ${item.last_license_issued ? dateLabel(item.last_license_issued) : "-"}`;
    meta.append(email, active, last);
    const actions = document.createElement("div"); actions.className = "actions";
    const history = document.createElement("div"); history.className = "device-list"; history.hidden = true;
    const historyButton = createButton("고객 라이선스 내역", "secondary", async () => {
      history.hidden = !history.hidden; if (history.hidden) return;
      history.replaceChildren();
      try {
        const data = await api("/v1/admin/customers/" + encodeURIComponent(item.id) + "/licenses");
        if (!data.licenses || !data.licenses.length) { history.textContent = "발급된 라이선스가 없습니다."; return; }
        history.replaceChildren();
        data.licenses.forEach(license => {
          const row = document.createElement("div"); row.className = "device-row";
          const info = document.createElement("div"); info.className = "device-info";
          const title = document.createElement("strong"); title.textContent = license.license_ref || license.id;
          const detail = document.createElement("div"); detail.className = "muted";
          detail.textContent = statusLabel(effectiveLicenseStatus(license)) + " · 만료: " + (license.expires_at == null ? "영구" : dateLabel(license.expires_at)) + " · 기기: " + (Number(license.active_devices) || 0) + "/" + (Number(license.max_devices) || 1);
          info.append(title, detail); row.append(info); history.append(row);
        });
      } catch (error) { history.textContent = error.message; }
    });
    actions.append(historyButton); card.append(top, meta, actions, history); root.append(card);
  }
}

function renderEvents() {
  const root = $("events");
  root.replaceChildren();
  if (!eventItems.length) {
    const empty = document.createElement("div");
    empty.className = "empty";
    empty.textContent = "감사 기록이 없습니다.";
    root.append(empty);
    return;
  }
  const labels = {
    issued: ["발급", "+"],
    activated: ["기기 활성화", "A"],
    deactivated: ["기기 비활성화", "−"],
    admin_device_deactivated: ["관리자 기기 해제", "−"],
    email_sent: ["발급 이메일 전송", "✉"],
    email_failed: ["발급 이메일 실패", "!"],
    key_viewed: ["발급 키 조회", "K"],
    admin_reissue: ["키 재발급", "↻"],
    extended: ["기간 연장", "↻"],
    revoked: ["라이선스 정지", "!"]
  };
  for (const item of eventItems) {
    const row = document.createElement("div");
    row.className = "event-row";
    const icon = document.createElement("span");
    icon.className = "event-icon";
    icon.textContent = (labels[item.event_type] || [item.event_type, "·"])[1];
    const info = document.createElement("div");
    info.className = "event-info";
    const title = document.createElement("strong");
    title.className = "event-title";
    title.textContent = (labels[item.event_type] || [item.event_type])[0];
    const detail = document.createElement("div");
    detail.className = "event-detail muted";
    const ref = item.license_ref || "연결된 라이선스 없음";
    const metadata = item.metadata && Object.keys(item.metadata).length
      ? ` · ${JSON.stringify(item.metadata)}` : "";
    detail.textContent = `${dateLabel(item.created_at)} · ${ref} · ${item.actor || "system"}${metadata}`;
    info.append(title, detail);
    row.append(icon, info);
    root.append(row);
  }
}

function renderSupportTickets() {
  const root = $("supportTickets");
  root.replaceChildren();
  if (!supportItems.length) {
    const empty = document.createElement("div"); empty.className = "empty";
    empty.textContent = "접수된 고객 문의가 없습니다."; root.append(empty); return;
  }
  for (const item of supportItems) {
    const card = document.createElement("article"); card.className = "license-card";
    const title = document.createElement("strong"); title.textContent = "[" + item.ticket_ref + "] " + item.subject;
    const meta = document.createElement("p"); meta.className = "muted";
    meta.textContent = item.category + " · " + item.status + " · " + dateLabel(item.created_at) + " · " + (item.email || "회신 이메일 미제공");
    const message = document.createElement("p"); message.textContent = item.message; message.style.whiteSpace = "pre-wrap";
    card.append(title, meta, message);
    if (item.admin_reply) { const old = document.createElement('p'); old.className = 'notice'; old.textContent = '기존 답변: ' + item.admin_reply; old.style.whiteSpace = 'pre-wrap'; card.append(old); }
    const reply = document.createElement('textarea'); reply.rows = 3; reply.maxLength = 5000; reply.placeholder = '고객에게 전달할 답변'; reply.value = item.admin_reply || '';
    reply.style.cssText = 'width:100%;margin:8px 0;padding:12px;border-radius:10px;background:#0b1424;color:#f1f6ff;border:1px solid #344765;resize:vertical';
    const actions = document.createElement('div'); actions.className = 'actions';
    const status = document.createElement('select');
    for (const pair of [['answered','답변 완료'],['in_progress','처리 중'],['closed','종료']]) { const option = document.createElement('option'); option.value = pair[0]; option.textContent = pair[1]; status.append(option); }
    status.value = item.status === 'open' ? 'answered' : item.status;
    const send = createButton('답변 저장', 'secondary', async () => {
      if (reply.value.trim().length < 2) { setStatus('답변을 2자 이상 입력하세요.', 'error'); return; }
      send.disabled = true;
      try { await api('/v1/admin/support/tickets/' + encodeURIComponent(item.id) + '/reply', { method: 'POST', body: JSON.stringify({ reply: reply.value.trim(), status: status.value }) }); await load(); setStatus('고객 문의 답변을 저장했습니다.', 'ok'); }
      catch (error) { setStatus(error.message, 'error'); send.disabled = false; }
    });
    actions.append(status, send); card.append(reply, actions); root.append(card);
  }
}

async function mutateAndReload(action, successMessage) {
  if (!adminSession || loading) return false;
  setBusy(true);
  try {
    await action();
  } catch (error) {
    setStatus(error.message, "error");
    return false;
  } finally {
    setBusy(false);
  }
  try {
    await load();
    setStatus(successMessage, "ok");
    return true;
  } catch {
    return false;
  }
}

async function load() {
  if (!adminSession || loading) return;
  setBusy(true);
  try {
    const [licenses, applications, audit, customers, support] = await Promise.all([
      api("/v1/admin/licenses"),
      api("/v1/admin/licenses/applications"),
      api("/v1/admin/events"),
      api("/v1/admin/customers"),
      api("/v1/admin/support/tickets")
    ]);
    licenseItems = licenses.licenses || [];
    applicationItems = applications.applications || [];
    eventItems = audit.events || [];
    customerItems = customers.customers || [];
    supportItems = support.tickets || [];
    renderSummary();
    renderLicenseApplications();
    renderLicenses();
    renderEvents();
    renderCustomers();
    renderSupportTickets();
    $("dashboard").hidden = false;
    $("authPanel").hidden = true;
    setStatus("관리자 인증 성공", "ok");
  } catch (error) {
    setStatus(error.message, "error");
    throw error;
  } finally {
    setBusy(false);
  }
}

async function authConfiguration() {
  const config = await api('/v1/admin/auth/config');
  if (!config.enabled || typeof config.authBaseUrl !== 'string' || !config.authBaseUrl.startsWith('https://')) {
    throw new Error('Neon Managed Auth 설정을 확인할 수 없습니다.');
  }
  return config.authBaseUrl.replace(/\/+$/, '');
}
async function neonAuthRequest(authBaseUrl, path, method, body = null) {
  const response = await fetch(authBaseUrl + path, {
    method,
    credentials: 'include',
    cache: 'no-store',
    headers: { accept: 'application/json', ...(body ? { 'content-type': 'application/json' } : {}) },
    ...(body ? { body: JSON.stringify(body) } : {})
  });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(data.message || data.error || `Neon Auth 요청에 실패했습니다. (HTTP ${response.status})`);
  return data;
}
async function sendAdminOtp() {
  if (loading) return;
  const email = $('adminEmail').value.trim();
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254) {
    setStatus('관리자 이메일 주소를 확인하세요.', 'error');
    return;
  }
  setBusy(true);
  try {
    const authBaseUrl = await authConfiguration();
    await neonAuthRequest(authBaseUrl, '/email-otp/send-verification-otp', 'POST', { email, type: 'sign-in' });
    $('otpRow').hidden = false;
    $('adminOtp').focus();
    setStatus('관리자 이메일로 인증 코드를 발송했습니다. 받은 코드를 입력하세요.', 'ok');
  } catch (error) {
    setStatus(error.message, 'error');
  } finally {
    setBusy(false);
  }
}
async function completeAdminOtpSignIn() {
  if (loading) return;
  const email = $('adminEmail').value.trim();
  const otp = $('adminOtp').value.trim();
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254) {
    setStatus('관리자 이메일 주소를 확인하세요.', 'error');
    return;
  }
  if (!/^\d{4,8}$/.test(otp)) {
    setStatus('이메일로 받은 4~8자리 인증 코드를 입력하세요.', 'error');
    return;
  }
  setBusy(true);
  try {
    const authBaseUrl = await authConfiguration();
    await neonAuthRequest(authBaseUrl, '/sign-in/email-otp', 'POST', { email, otp });
    const sessionResponse = await neonAuthRequest(authBaseUrl, '/get-session', 'GET');
    const sessionToken = sessionResponse.session && sessionResponse.session.token;
    if (typeof sessionToken !== 'string' || sessionToken.length < 32 || sessionToken.length > 512) {
      throw new Error('Neon Auth에서 유효한 관리자 세션 토큰을 받지 못했습니다.');
    }
    await api('/v1/admin/auth/neon-session', { method: 'POST', body: JSON.stringify({ sessionToken }) });
    adminSession = true;
    // load() owns the loading flag; release the OTP form's busy lock first.
    setBusy(false);
    await load();
  } catch (error) {
    adminSession = false;
    setStatus(error.message, 'error');
  } finally {
    setBusy(false);
  }
}
$('sendCode').addEventListener('click', sendAdminOtp);
$('connect').addEventListener('click', completeAdminOtpSignIn);
function syncPlanPreset() {
  const preset = $("planPreset").value;
  if (preset === "lifetime") {
    $("days").value = "0";
    $("days").disabled = true;
  } else if (preset === "custom") {
    $("days").disabled = false;
  } else {
    $("days").value = ({ annual_365d: 365, monthly_30d: 30, quarterly_90d: 90, short_7d: 7 })[preset];
    $("days").disabled = true;
  }
}
$("planPreset").addEventListener("change", syncPlanPreset);
syncPlanPreset();

$("issue").addEventListener("click", async () => {
  if (!adminSession || loading) {
    setStatus("먼저 관리자 인증을 진행하세요.", "error");
    return;
  }
  let input;
  try {
    input = validateIssueInput($("days").value, $("devices").value, $("planPreset").value);
  } catch (error) {
    setStatus(error.message, "error");
    return;
  }
  setBusy(true);
  let data;
  try {
    const name = $("customerName").value.trim();
    const email = $("customerEmail").value.trim();
    const orderRef = $("orderRef").value.trim();
    if ((name || email || orderRef) && (!name || !email)) {
      setStatus("고객명과 이메일을 함께 입력하세요.", "error");
      return;
    }
    data = await api("/v1/admin/licenses", {
      method: "POST",
      body: JSON.stringify({ ...input, ...(name && email ? { customer: { name, email, orderRef } } : {}) })
    });
  } catch (error) {
    setStatus(error.message, "error");
    return;
  } finally {
    setBusy(false);
  }
  $("key").textContent = data.licenseKey;
  $("issued").hidden = false;
  try {
    await load();
    setStatus("발급 완료. 키는 지금 한 번만 표시됩니다.", "ok");
  } catch {
    setStatus("라이선스는 발급됐지만 목록 새로고침에 실패했습니다. 발급 키를 안전하게 보관하세요.", "error");
  }
});

$("copy").addEventListener("click", async () => {
  const value = $("key").textContent;
  try {
    await navigator.clipboard.writeText(value);
    setStatus("라이선스 키를 복사했습니다.", "ok");
  } catch {
    setStatus("복사할 수 없습니다. 키를 직접 선택해 복사하세요.", "error");
  }
});

$("refreshApplications").addEventListener("click", async () => {
  try { await load(); setStatus("PRO 신청 목록을 새로고침했습니다.", "ok"); }
  catch (error) { setStatus(error.message, "error"); }
});
$("refresh").addEventListener("click", async () => {
  try { await load(); }
  catch { /* The status line already contains the API error. */ }
});
$("disconnect").addEventListener("click", async () => {
  try { await api("/v1/admin/auth/logout", { method: "POST", body: "{}" }); } catch {}
  adminSession = false;
  licenseItems = [];
  applicationItems = [];
  eventItems = [];
  customerItems = [];
  supportItems = [];
  $("dashboard").hidden = true;
  $("authPanel").hidden = false;
  $("issued").hidden = true;
  $("key").textContent = "";
  $("search").value = "";
  $("statusFilter").value = "all";
  $("sortOrder").value = "newest";
  setStatus("관리자 연결이 종료되었습니다.");
});
$("search").addEventListener("input", renderLicenses);
$("customerSearch").addEventListener("input", renderCustomers);
$("refreshCustomers").addEventListener("click", async () => {
  try {
    const data = await api("/v1/admin/customers");
    customerItems = data.customers || [];
    renderCustomers();
    setStatus("고객 목록을 새로고침했습니다.", "ok");
  } catch (error) { setStatus(error.message, "error"); }
});
$("statusFilter").addEventListener("change", renderLicenses);
$("sortOrder").addEventListener("change", renderLicenses);

// Restore the revocable Guardian administrator cookie after a page reload.
(async () => {
  try {
    const result = await api("/v1/admin/auth/verify");
    if (result.authenticated) { adminSession = true; await load(); }
  } catch { /* No active administrator session. */ }
})();
