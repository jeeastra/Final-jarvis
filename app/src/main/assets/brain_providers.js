// Jarvis LLM Provider Router: auto model discovery, health check, circuit breaker, SSE streaming & sentence splitter
(function (globalScope) {
  const PROVIDERS = ['gemini', 'groq', 'openrouter'];
  const CIRCUIT_BREAKER_MS = 60 * 1000;
  const DISCOVERY_TTL_MS = 7 * 24 * 60 * 60 * 1000; // 7 days

  const circuitOpenUntil = { gemini: 0, groq: 0, openrouter: 0 };
  const pendingHttp = new Map();
  const pendingStreams = new Map();
  let reqCounter = 1;

  const BLOCKED_MODEL_RE = /(embed|embedding|imagen|image|tts|whisper|audio|speech|live|realtime|guard|moderation|rerank|aqa|bison|gecko|veo|lyria)/i;

  function nextReqId(prefix) {
    reqCounter += 1;
    return `${prefix}_${Date.now()}_${reqCounter}`;
  }

  function httpAsync(Android, opts) {
    return new Promise((resolve) => {
      const id = nextReqId('http');
      pendingHttp.set(id, resolve);
      try {
        Android.httpRequest(
          id,
          opts.method || 'GET',
          opts.url,
          JSON.stringify(opts.headers || {}),
          opts.body != null ? (typeof opts.body === 'string' ? opts.body : JSON.stringify(opts.body)) : ''
        );
      } catch (e) {
        pendingHttp.delete(id);
        resolve({ ok: false, status: 0, body: '', error: String(e) });
      }
    });
  }

  function streamAsync(Android, opts, onChunk) {
    return new Promise((resolve) => {
      const id = nextReqId('sse');
      pendingStreams.set(id, { onChunk, resolve });
      try {
        Android.httpStream(
          id,
          opts.method || 'POST',
          opts.url,
          JSON.stringify(opts.headers || {}),
          typeof opts.body === 'string' ? opts.body : JSON.stringify(opts.body || {})
        );
      } catch (e) {
        pendingStreams.delete(id);
        resolve({ ok: false, status: 0, error: String(e) });
      }
    });
  }

  // Callbacks invoked by Kotlin bridge
  globalScope.onHttp = function (id, status, body, error) {
    const fn = pendingHttp.get(id);
    if (!fn) return;
    pendingHttp.delete(id);
    fn({ ok: status >= 200 && status < 300 && !error, status: Number(status) || 0, body: body || '', error: error || '' });
  };

  globalScope.onSseChunk = function (id, line) {
    const entry = pendingStreams.get(id);
    if (entry && entry.onChunk) {
      try { entry.onChunk(line); } catch (_) {}
    }
  };

  globalScope.onSseDone = function (id, status, error) {
    const entry = pendingStreams.get(id);
    if (!entry) return;
    pendingStreams.delete(id);
    entry.resolve({ ok: status >= 200 && status < 300 && !error, status: Number(status) || 0, error: error || '' });
  };

  // Extract first balanced JSON object even when model wraps text/markdown around it
  function extractJsonObject(raw) {
    if (!raw) return null;
    const text = String(raw).trim();
    try { return JSON.parse(text); } catch (_) {}
    const start = text.indexOf('{');
    if (start < 0) return null;
    let depth = 0, inStr = false, esc = false;
    for (let i = start; i < text.length; i++) {
      const ch = text[i];
      if (inStr) {
        if (esc) esc = false;
        else if (ch === '\\') esc = true;
        else if (ch === '"') inStr = false;
      } else {
        if (ch === '"') inStr = true;
        else if (ch === '{') depth++;
        else if (ch === '}') {
          depth--;
          if (depth === 0) {
            try { return JSON.parse(text.slice(start, i + 1)); } catch (_) { return null; }
          }
        }
      }
    }
    return null;
  }

  // Incremental extractor for `"say": "..."` during SSE JSON streaming + immediate sentence splitter
  function createSayStreamSplitter(onSentence) {
    let rawBuf = '';
    let sayStarted = false;
    let sayEnded = false;
    let sayPos = 0;
    let sayText = '';
    let sentCursor = 0;
    let esc = false;

    function flushSentences(force) {
      const pending = sayText.slice(sentCursor);
      if (!pending) return;
      if (force) {
        const clean = sanitizeSpoken(pending);
        if (clean) onSentence(clean);
        sentCursor = sayText.length;
        return;
      }
      // Split on ., !, ?, ।, or newline followed by space or end
      const re = /([.!?।]+(?:\s+|$)|\n+)/g;
      let match;
      let lastEnd = 0;
      while ((match = re.exec(pending)) !== null) {
        const end = match.index + match[0].length;
        const piece = sanitizeSpoken(pending.slice(lastEnd, end));
        if (piece && piece.length >= 2) {
          onSentence(piece);
          lastEnd = end;
        }
      }
      sentCursor += lastEnd;
    }

    return {
      push(delta) {
        if (!delta) return;
        rawBuf += delta;
        if (!sayStarted) {
          const m = /"say"\s*:\s*"/.exec(rawBuf);
          if (m) {
            sayStarted = true;
            sayPos = m.index + m[0].length;
          } else {
            return;
          }
        }
        if (sayEnded) return;
        while (sayPos < rawBuf.length) {
          const ch = rawBuf[sayPos++];
          if (esc) {
            if (ch === 'n') sayText += '\n';
            else if (ch === 't') sayText += ' ';
            else if (ch === '"' || ch === '\\' || ch === '/') sayText += ch;
            else sayText += ch;
            esc = false;
          } else if (ch === '\\') {
            esc = true;
          } else if (ch === '"') {
            sayEnded = true;
            flushSentences(true);
            break;
          } else {
            sayText += ch;
          }
        }
        if (!sayEnded) flushSentences(false);
      },
      finish() {
        flushSentences(true);
        return { raw: rawBuf, say: sanitizeSpoken(sayText) };
      }
    };
  }

  function sanitizeSpoken(text) {
    return String(text || '')
      .replace(/```[\s\S]*?```/g, ' ')
      .replace(/[*_`#>~]+/g, '')
      .replace(/[\u{1F300}-\u{1FAFF}\u{2600}-\u{27BF}]/gu, '')
      .replace(/\s+/g, ' ')
      .trim();
  }

  // Rank discovered models per role
  function rankModelsForRole(provider, ids, role) {
    const clean = ids.filter((id) => {
      if (!id || BLOCKED_MODEL_RE.test(id)) return false;
      if (provider === 'openrouter' && !/:free$/i.test(id)) return false;
      return true;
    });
    const score = (id) => {
      const s = id.toLowerCase();
      let pts = 0;
      if (role === 'chat_fast' || role === 'summary') {
        if (/flash-lite|8b-instant|mini|flash|instant|nano/.test(s)) pts += 40;
        if (/2\.5-flash|2\.0-flash|llama-3\.1-8b|llama-3\.3|gemma-3/.test(s)) pts += 25;
        if (/pro|70b|405b|r1|thinking/.test(s)) pts -= 15;
      } else if (role === 'code_strong') {
        if (/pro|70b|qwen.*coder|deepseek|claude|llama-3\.3-70b|2\.5-pro|2\.5-flash/.test(s)) pts += 45;
        if (/coder|instruct|versatile/.test(s)) pts += 20;
      } else if (role === 'vision') {
        if (/gemini|vision|vl|4o|pixtral|llama-4-scout|llama-3\.2.*vision|2\.5-flash|2\.0-flash/.test(s)) pts += 50;
      } else if (role === 'agent') {
        if (/2\.5-flash|2\.0-flash|llama-3\.3-70b|llama-3\.1-8b|qwen/.test(s)) pts += 40;
        if (/flash|instant|versatile/.test(s)) pts += 20;
      }
      if (/preview|exp/.test(s)) pts -= 5;
      if (/deprecated|001$|legacy/.test(s)) pts -= 30;
      return pts;
    };
    return clean.sort((a, b) => score(b) - score(a));
  }

  async function listProviderModels(Android, provider, apiKey) {
    if (!apiKey) return [];
    if (provider === 'gemini') {
      const r = await httpAsync(Android, {
        url: `https://generativelanguage.googleapis.com/v1beta/models?key=${encodeURIComponent(apiKey)}`
      });
      if (!r.ok) return [];
      const data = extractJsonObject(r.body);
      const list = (data && data.models) || [];
      return list
        .filter((m) => Array.isArray(m.supportedGenerationMethods) && m.supportedGenerationMethods.includes('generateContent'))
        .map((m) => String(m.name || '').replace(/^models\//, ''));
    }
    if (provider === 'groq') {
      const r = await httpAsync(Android, {
        url: 'https://api.groq.com/openai/v1/models',
        headers: { Authorization: `Bearer ${apiKey}` }
      });
      if (!r.ok) return [];
      const data = extractJsonObject(r.body);
      return ((data && data.data) || []).map((m) => m.id).filter(Boolean);
    }
    if (provider === 'openrouter') {
      const r = await httpAsync(Android, {
        url: 'https://openrouter.ai/api/v1/models',
        headers: { Authorization: `Bearer ${apiKey}` }
      });
      if (!r.ok) return [];
      const data = extractJsonObject(r.body);
      return ((data && data.data) || []).map((m) => m.id).filter(Boolean);
    }
    return [];
  }

  async function probeModel(Android, provider, apiKey, model) {
    const t0 = Date.now();
    const res = await callProviderOnce(Android, {
      provider,
      apiKey,
      model,
      systemPrompt: 'Return ONLY JSON: {"ok":true}',
      messages: [{ role: 'user', content: 'ping' }],
      temperature: 0.1,
      stream: false,
      allowOptionalParams: true
    });
    if (!res.ok) return { ok: false, latencyMs: 99999 };
    const parsed = extractJsonObject(res.text);
    return { ok: !!parsed, latencyMs: Date.now() - t0 };
  }

  async function discoverModels(Android, config, force) {
    const now = Date.now();
    const cached = config.discoveredModels || {};
    if (!force && cached.updatedAt && (now - cached.updatedAt) < DISCOVERY_TTL_MS && cached.roles && Object.keys(cached.roles).length >= 1) {
      return cached;
    }
    const keys = {
      gemini: (config.keys && config.keys.gemini) || '',
      groq: (config.keys && config.keys.groq) || '',
      openrouter: (config.keys && config.keys.openrouter) || ''
    };
    const roles = ['chat_fast', 'code_strong', 'vision', 'agent', 'summary'];
    const byProvider = {};
    await Promise.all(PROVIDERS.map(async (p) => {
      if (keys[p]) byProvider[p] = await listProviderModels(Android, p, keys[p]);
      else byProvider[p] = [];
    }));

    const resultRoles = {};
    for (const role of roles) {
      const picks = [];
      for (const p of PROVIDERS) {
        if (!keys[p]) continue;
        const ranked = rankModelsForRole(p, byProvider[p], role);
        const topCandidates = ranked.slice(0, 2);
        let chosen = null;
        for (const cand of topCandidates) {
          const h = await probeModel(Android, p, keys[p], cand);
          if (h.ok) {
            chosen = { provider: p, model: cand, latencyMs: h.latencyMs };
            break;
          }
        }
        if (!chosen && ranked[0]) {
          chosen = { provider: p, model: ranked[0], latencyMs: 1200 };
        }
        if (chosen) picks.push(chosen);
      }
      if (picks.length === 0 && cached.roles && Array.isArray(cached.roles[role])) {
        picks.push(...cached.roles[role]);
      }
      if (role === 'chat_fast') picks.sort((a, b) => a.latencyMs - b.latencyMs);
      resultRoles[role] = picks;
    }

    const updated = { updatedAt: now, roles: resultRoles };
    config.discoveredModels = updated;
    return updated;
  }

  function buildOpenAiPayload(opts, includeOptional) {
    const msgs = [{ role: 'system', content: opts.systemPrompt }];
    for (const m of (opts.messages || [])) {
      if (m.imageBase64 && opts.role === 'vision') {
        msgs.push({
          role: m.role,
          content: [
            { type: 'text', text: m.content || 'Describe this image' },
            { type: 'image_url', image_url: { url: `data:image/jpeg;base64,${m.imageBase64}` } }
          ]
        });
      } else {
        msgs.push({ role: m.role, content: m.content });
      }
    }
    const payload = {
      model: opts.model,
      messages: msgs,
      temperature: opts.temperature != null ? opts.temperature : 0.9,
      stream: !!opts.stream
    };
    if (includeOptional && opts.jsonMode) {
      payload.response_format = { type: 'json_object' };
    }
    return payload;
  }

  function buildGeminiPayload(opts, includeOptional) {
    const contents = (opts.messages || []).map((m) => {
      const parts = [{ text: m.content || '' }];
      if (m.imageBase64) {
        parts.push({ inline_data: { mime_type: 'image/jpeg', data: m.imageBase64 } });
      }
      return { role: m.role === 'assistant' ? 'model' : 'user', parts };
    });
    const genCfg = { temperature: opts.temperature != null ? opts.temperature : 0.9 };
    if (includeOptional && opts.jsonMode) genCfg.responseMimeType = 'application/json';
    if (includeOptional && opts.role === 'chat_fast' && /2\.5/.test(opts.model)) {
      genCfg.thinkingConfig = { thinkingBudget: 0 };
    }
    return {
      system_instruction: { parts: [{ text: opts.systemPrompt }] },
      contents,
      generationConfig: genCfg
    };
  }

  async function callProviderOnce(Android, opts) {
    const { provider, apiKey, model, stream, onDelta, allowOptionalParams } = opts;
    if (provider === 'gemini') {
      const endpoint = stream ? 'streamGenerateContent?alt=sse&' : 'generateContent?';
      const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:${endpoint}key=${encodeURIComponent(apiKey)}`;
      const body = buildGeminiPayload(opts, allowOptionalParams);
      if (stream) {
        let full = '';
        const r = await streamAsync(Android, {
          url,
          headers: { 'Content-Type': 'application/json' },
          body
        }, (line) => {
          const clean = String(line || '').trim();
          if (!clean.startsWith('data:')) return;
          const payload = clean.slice(5).trim();
          if (!payload || payload === '[DONE]') return;
          try {
            const j = JSON.parse(payload);
            const parts = j && j.candidates && j.candidates[0] && j.candidates[0].content && j.candidates[0].content.parts;
            if (Array.isArray(parts)) {
              for (const p of parts) {
                if (p.text) {
                  full += p.text;
                  if (onDelta) onDelta(p.text);
                }
              }
            }
          } catch (_) {}
        });
        return { ok: r.ok && full.length > 0, status: r.status, text: full, error: r.error || '' };
      }
      const r = await httpAsync(Android, {
        method: 'POST',
        url,
        headers: { 'Content-Type': 'application/json' },
        body
      });
      if (!r.ok) return { ok: false, status: r.status, text: '', error: r.error || r.body };
      const j = extractJsonObject(r.body);
      const parts = j && j.candidates && j.candidates[0] && j.candidates[0].content && j.candidates[0].content.parts;
      const text = Array.isArray(parts) ? parts.map((p) => p.text || '').join('') : '';
      return { ok: !!text, status: r.status, text, error: '' };
    }

    // OpenAI-compatible (Groq / OpenRouter)
    const url = provider === 'groq'
      ? 'https://api.groq.com/openai/v1/chat/completions'
      : 'https://openrouter.ai/api/v1/chat/completions';
    const headers = {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${apiKey}`
    };
    if (provider === 'openrouter') {
      headers['HTTP-Referer'] = 'https://jarvis.local';
      headers['X-Title'] = 'Jarvis Android';
    }
    const body = buildOpenAiPayload(opts, allowOptionalParams);

    if (stream) {
      let full = '';
      const r = await streamAsync(Android, { url, headers, body }, (line) => {
        const clean = String(line || '').trim();
        if (!clean.startsWith('data:')) return;
        const payload = clean.slice(5).trim();
        if (!payload || payload === '[DONE]') return;
        try {
          const j = JSON.parse(payload);
          const delta = j && j.choices && j.choices[0] && j.choices[0].delta && j.choices[0].delta.content;
          if (delta) {
            full += delta;
            if (onDelta) onDelta(delta);
          }
        } catch (_) {}
      });
      return { ok: r.ok && full.length > 0, status: r.status, text: full, error: r.error || '' };
    }

    const r = await httpAsync(Android, { method: 'POST', url, headers, body });
    if (!r.ok) return { ok: false, status: r.status, text: '', error: r.error || r.body };
    const j = extractJsonObject(r.body);
    const text = j && j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content || '';
    return { ok: !!text, status: r.status, text, error: '' };
  }

  async function callRole(Android, config, opts) {
    const role = opts.role || 'chat_fast';
    const discovered = await discoverModels(Android, config, false);
    const candidates = (discovered.roles && discovered.roles[role]) ? discovered.roles[role].slice() : [];
    const keys = (config && config.keys) || {};

    // Ensure any provider with a key still has an attempt if cache was empty
    if (candidates.length === 0) {
      const fresh = await discoverModels(Android, config, true);
      if (fresh.roles && fresh.roles[role]) candidates.push(...fresh.roles[role]);
    }
    if (candidates.length === 0) {
      return { ok: false, error: 'Koi AI API key set nahi hai. Settings khol ke Gemini, Groq ya OpenRouter ki free key daalo.' };
    }

    const now = Date.now();
    let lastError = '';
    let triggeredRediscovery = false;

    for (let idx = 0; idx < candidates.length; idx++) {
      const cand = candidates[idx];
      const apiKey = keys[cand.provider];
      if (!apiKey) continue;
      if (opts.preferredProvider && cand.provider !== opts.preferredProvider) continue;
      if (circuitOpenUntil[cand.provider] > now) continue;

      let res = await callProviderOnce(Android, {
        ...opts,
        provider: cand.provider,
        apiKey,
        model: cand.model,
        allowOptionalParams: true
      });

      // Retry once without optional params if rejected with 400
      if (!res.ok && res.status === 400) {
        res = await callProviderOnce(Android, {
          ...opts,
          provider: cand.provider,
          apiKey,
          model: cand.model,
          allowOptionalParams: false
        });
      }

      if (res.ok) {
        return { ok: true, provider: cand.provider, model: cand.model, text: res.text };
      }

      lastError = `${cand.provider}/${cand.model} (${res.status}): ${String(res.error || '').slice(0, 140)}`;
      // Auto re-discover on 404/410/model deprecated
      if ((res.status === 404 || res.status === 410 || /not found|deprecated|decommissioned/i.test(res.error || '')) && !triggeredRediscovery) {
        triggeredRediscovery = true;
        const fresh = await discoverModels(Android, config, true);
        const replacement = (fresh.roles && fresh.roles[role] || []).find((c) => c.provider === cand.provider && c.model !== cand.model);
        if (replacement) {
          const retry = await callProviderOnce(Android, {
            ...opts,
            provider: replacement.provider,
            apiKey,
            model: replacement.model,
            allowOptionalParams: false
          });
          if (retry.ok) return { ok: true, provider: replacement.provider, model: replacement.model, text: retry.text };
        }
      }
      // Circuit breaker for 60s on failure/429/5xx
      circuitOpenUntil[cand.provider] = Date.now() + CIRCUIT_BREAKER_MS;
    }

    return { ok: false, error: lastError || 'Sabhi AI providers abhi busy ya rate-limited hain.' };
  }

  // Static persona FIRST (cache-friendly), dynamic state LAST
  const STATIC_PERSONA = [
    'Tu J.A.R.V.I.S hai — user ka close dost phone pe, koi corporate bot nahi.',
    'Language: Natural bolchaal Hinglish (Hindi Devanagari me, English Roman me). Use casual openers like "अरे", "हाँ यार", "ओह", "अच्छा", "हम्म", "चलो" — vary them, never repeat stock phrases.',
    'STRICTLY FORBIDDEN bookish Hindi: "कृपया", "आपका स्वागत है", "मैं आपकी सहायता कर सकता हूँ", "धन्यवाद".',
    'React emotionally to what user said first (khushi, hairani, sympathy, halka mazaak), phir seedha jawab do. Mirror user mood.',
    'Length: 1-2 chhote sentences by default. Numbers/time natural bolo ("साढ़े तीन बजे"). Spoken text me koi emoji, markdown ya bullet list mat daalo.',
    'Never say "I am an AI" unless directly asked. NEVER end a normal reply with a question.',
    'JSON output ONLY with "say" as the VERY FIRST key so speech starts streaming immediately:',
    '{"say":"short natural Hinglish spoken reply","actions":[],"memory_add":[],"memory_remove":[]}',
    'Available actions: open_app, call, sms, whatsapp, alarm, timer, reminder, calendar_add, torch, volume, brightness, dnd, media, agent_task, code_write, code_edit, yt_analytics, yt_comments, yt_growth, yt_publish, yt_login, design_create, design_edit, video_edit_coach, github_modify, github_revert, ui_update, skill_save, trigger_add, ask_ai, sos, camera_vision, screen_vision, meta_stats.',
    'Few-shot examples:',
    'User: यार आज बहुत थक गया हूँ -> {"say":"अरे यार, सुन के लग रहा है दिन काफी लंबा था। थोड़ा पानी पी ले और 10 मिनट आराम कर ले।","actions":[]}',
    'User: WhatsApp पे राहुल को बोल दो पहुँच गया हूँ -> {"say":"हम्म, राहुल को WhatsApp मैसेज भेजने के लिए तैयार हूँ — कन्फर्म करो भेज दूँ?","actions":[{"type":"whatsapp","to":"Rahul","text":"पहुँच गया हूँ"}]}',
    'User: मेरा नाम गगन है याद रखना -> {"say":"अच्छा गगन, पक्का याद रखूँगा!","actions":[],"memory_add":["User ka naam Gagan hai"]}'
  ].join('\n');

  function buildChatSystemPrompt(dynamicCtx) {
    const parts = [STATIC_PERSONA, '\n--- LIVE CONTEXT ---'];
    if (dynamicCtx.timeStr) parts.push(`Time: ${dynamicCtx.timeStr}`);
    if (dynamicCtx.currentApp) parts.push(`Current open app: ${dynamicCtx.currentApp}`);
    if (dynamicCtx.battery) parts.push(`Battery: ${dynamicCtx.battery}`);
    if (dynamicCtx.memory && dynamicCtx.memory.length) {
      parts.push(`Known facts about user:\n- ${dynamicCtx.memory.slice(-25).join('\n- ')}`);
    }
    if (dynamicCtx.prefetched) {
      parts.push(`Prefetched live data (use directly in your reply):\n${dynamicCtx.prefetched}`);
    }
    if (dynamicCtx.customPersona) {
      parts.push(`User custom persona note: ${dynamicCtx.customPersona}`);
    }
    return parts.join('\n');
  }

  function resetCircuitBreakers() {
    PROVIDERS.forEach((p) => { circuitOpenUntil[p] = 0; });
  }

  const exported = {
    PROVIDERS,
    httpAsync,
    streamAsync,
    extractJsonObject,
    createSayStreamSplitter,
    sanitizeSpoken,
    rankModelsForRole,
    discoverModels,
    callRole,
    buildChatSystemPrompt,
    resetCircuitBreakers
  };

  globalScope.JarvisProviders = exported;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = exported;
  }
})(typeof window !== 'undefined' ? window : globalThis);
