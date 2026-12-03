// Jarvis Brain Core Orchestrator: state/emoji protocol, confirmation+PIN, monitor alerts, curiosity, skills & runtime entrypoints
(function (globalScope) {
  const PROVIDERS = globalScope.JarvisProviders || (typeof require === 'function' ? require('./brain_providers.js') : null);
  const TOOLS = globalScope.JarvisTools || (typeof require === 'function' ? require('./brain_tools.js') : null);
  const SKILLS = globalScope.JarvisSkills || (typeof require === 'function' ? require('./brain_skills.js') : null);

  function createBrain(Android) {
    let config = loadJson('config.json', defaultConfig());
    let memory = loadJson('memory.json', []);
    let triggers = loadJson('triggers.json', defaultTriggers());
    let reminders = loadJson('reminders.json', []);
    let uiConfig = loadJson('ui.json', defaultUi());
    let history = [];
    let pendingConfirm = null; // { prompt, requirePin, resolve }
    let sosTimer = null;
    let lastUserInteraction = Date.now();
    let curiosityState = { date: todayStr(), count: 0 };
    let alertThrottle = new Map();
    const speechQueue = [];
    let isBusy = false;
    const loadedSkills = new Map();

    const triggerEngine = TOOLS.createTriggerEngine(
      () => triggers,
      (rule, payload) => {
        if (isQuietHours()) {
          Android.log('chat_assistant', `🔕 (Quiet) ${rule.say || rule.on}`);
          return;
        }
        const msg = formatTriggerSay(rule.say, payload);
        if (msg) {
          queueSpeak(msg, rule.emoji || '🔔');
        }
      }
    );

    function defaultConfig() {
      return {
        wakeWord: 'jarvis',
        keys: { gemini: '', groq: '', openrouter: '', elevenlabs: '' },
        elevenlabsVoiceId: '',
        youtube: { clientId: '', clientSecret: '', apiKey: '', refreshToken: '', accessToken: '', expiresAt: 0 },
        meta: { token: '', accountId: '' },
        github: { token: '', repo: '', branch: 'main', commitToMain: false },
        safety: { confirmRisky: true, pin: '' },
        monitor: {
          quietStartHour: 23,
          quietEndHour: 7,
          dailyLimitMin: 240,
          breakEveryMin: 45,
          lateNightHour: 23,
          appLimits: { Instagram: 45, YouTube: 90 },
          speakAlerts: true,
          batteryLowPct: 18,
          overheatTempC: 42
        },
        curiosity: { enabled: true, maxPerDay: 3, idleMinutes: 30 },
        sos: { keyword: 'help me jarvis', contacts: [] },
        findPhone: { trustedNumber: '' },
        morningBrief: { hour: 8, minute: 0, enabled: false },
        agent: { maxSteps: 14, maxSeconds: 150 },
        customPersona: '',
        discoveredModels: { updatedAt: 0, roles: {} }
      };
    }

    function defaultTriggers() {
      return [
        { id: 'def_sms', on: 'sms', match: '', say: 'नया SMS आया है {sender} से: {body}', cooldown_s: 15, emoji: '💬', enabled: true },
        { id: 'def_call', on: 'call_ringing', match: '', say: '{caller} का कॉल आ रहा है।', cooldown_s: 10, emoji: '📞', enabled: true },
        { id: 'def_wa', on: 'notification', match: 'whatsapp', say: 'WhatsApp पर {title} का मैसेज आया: {text}', cooldown_s: 15, emoji: '💬', enabled: true }
      ];
    }

    function defaultUi() {
      return {
        title: 'J.A.R.V.I.S',
        bg: '#05060A',
        accent: '#FF8C1A',
        dim: '#A06A2C',
        card: '#0E1018',
        hueDeg: 0,
        fontSizeSp: 14,
        showChat: true
      };
    }

    function todayStr() {
      return new Date().toISOString().slice(0, 10);
    }

    function loadJson(file, fallback) {
      try {
        const raw = Android.readFile(file);
        if (!raw) return fallback;
        return JSON.parse(raw);
      } catch (_) {
        return fallback;
      }
    }

    function saveJson(file, obj) {
      try {
        Android.writeFile(file, JSON.stringify(obj, null, 2));
      } catch (_) {}
    }

    function reloadFromDisk() {
      config = { ...defaultConfig(), ...loadJson('config.json', {}) };
      memory = loadJson('memory.json', []);
      triggers = loadJson('triggers.json', defaultTriggers());
      reminders = loadJson('reminders.json', []);
      uiConfig = { ...defaultUi(), ...loadJson('ui.json', {}) };
      loadCustomSkills();
    }

    function loadCustomSkills() {
      loadedSkills.clear();
      try {
        const files = JSON.parse(Android.listFiles('skills') || '[]');
        for (const f of files) {
          if (!f.endsWith('.js')) continue;
          const code = Android.readFile(`skills/${f}`);
          if (!code) continue;
          try {
            const fn = new Function('Android', 'ctx', code);
            loadedSkills.set(f.replace(/\.js$/, ''), fn);
          } catch (e) {
            Android.log('error', `Skill ${f} load failed: ${e}`);
          }
        }
      } catch (_) {}
    }

    function isQuietHours() {
      const hr = new Date().getHours();
      const s = (config.monitor && config.monitor.quietStartHour) ?? 23;
      const e = (config.monitor && config.monitor.quietEndHour) ?? 7;
      if (s > e) return hr >= s || hr < e;
      return hr >= s && hr < e;
    }

    function formatTriggerSay(template, payload) {
      if (!template) return '';
      return String(template).replace(/\{(\w+)\}/g, (_, k) => String((payload && payload[k]) || ''));
    }

    function setState(st) {
      Android.log('state', st);
    }

    function setEmoji(em) {
      Android.log('emoji', em || '');
    }

    function queueSpeak(text, emoji) {
      const clean = PROVIDERS.sanitizeSpoken(text);
      if (!clean) return;
      speechQueue.push({ text: clean, emoji: emoji || '' });
      drainSpeechQueue();
    }

    function drainSpeechQueue() {
      if (!speechQueue.length) return;
      const item = speechQueue.shift();
      if (item.emoji) setEmoji(item.emoji);
      Android.log('chat_assistant', item.text);
      Android.speak(item.text);
    }

    function askConfirmation(questionText) {
      return new Promise((resolve) => {
        const requirePin = !!(config.safety && config.safety.pin);
        const prompt = requirePin
          ? `${questionText} कन्फर्म करने के लिए अपना PIN बोलो या "कैंसिल" कहो।`
          : `${questionText} "हाँ" या "नहीं" बोलो।`;
        pendingConfirm = { requirePin, resolve, createdAt: Date.now() };
        Android.log('chat_assistant', prompt);
        Android.speak(prompt);
      });
    }

    function handleConfirmationReply(text) {
      if (!pendingConfirm) return false;
      const t = String(text || '').trim().toLowerCase();
      const p = pendingConfirm;
      pendingConfirm = null;

      if (/(cancel|nahi|नहीं|mat karo|रोको|no\b)/i.test(t)) {
        p.resolve(false);
        return true;
      }
      if (p.requirePin) {
        const pin = String((config.safety && config.safety.pin) || '').trim();
        const digits = t.replace(/\D/g, '');
        if (pin && digits === pin) {
          p.resolve(true);
        } else {
          Android.log('chat_assistant', '⚠️ PIN गलत था, एक्शन कैंसिल कर दिया।');
          Android.speak('पिन गलत था यार, एक्शन कैंसिल कर दिया।');
          p.resolve(false);
        }
        return true;
      }
      if (/(haan|ha\b|yes|ok|kar do|bhej do|हाँ|हां|ठीक|कर दो)/i.test(t)) {
        p.resolve(true);
        return true;
      }
      p.resolve(false);
      return true;
    }

    // Main spoken/typed user input handler
    async function handleUserText(rawText, sourceTrust) {
      const text = String(rawText || '').trim();
      if (!text) return;
      const trust = sourceTrust || 'user';
      lastUserInteraction = Date.now();

      // Cancel active SOS during 6s window
      if (sosTimer && /(cancel|ruko|रुको|बंद|stop)/i.test(text)) {
        clearTimeout(sosTimer);
        sosTimer = null;
        setEmoji('✅');
        const msg = 'SOS कैंसिल कर दिया! सब ठीक है।';
        Android.log('chat_assistant', msg);
        Android.speak(msg);
        return;
      }

      // Check SOS keyword
      const sosKey = String((config.sos && config.sos.keyword) || 'help me jarvis').toLowerCase();
      if (trust === 'user' && sosKey && text.toLowerCase().includes(sosKey)) {
        triggerSos();
        return;
      }

      // Pending confirmation / PIN reply
      if (pendingConfirm) {
        Android.log('chat_user', text);
        handleConfirmationReply(text);
        return;
      }

      Android.log('chat_user', text);

      // Direct voice-command shortcuts for high-priority tools (YouTube login, revert, control test, usage report)
      const lower = text.toLowerCase();
      if (trust === 'user' && /(youtube login|यूट्यूब लॉगिन)/i.test(lower)) {
        setEmoji('▶️');
        Android.startYouTubeOAuth();
        const msg = 'YouTube OAuth लॉगिन ब्राउज़र में खोल दिया है, अनुमति दो फिर वापस आना।';
        Android.log('chat_assistant', msg);
        Android.speak(msg);
        return;
      }
      if (trust === 'user' && /(pichla badlav wapas|revert last|पिछला बदलाव वापस)/i.test(lower)) {
        setState('thinking');
        const r = await SKILLS.runGitHubRevertLast(Android, config, askConfirmation);
        saveJson('config.json', config);
        finishSingleReply(r.say, r.ok ? '✅' : '⚠️');
        return;
      }
      if (trust === 'user' && /(aaj ka usage|usage report|स्क्रीन टाइम)/i.test(lower)) {
        setEmoji('📊');
        const stats = safeParse(Android.getUsageStats(), { totalMinutes: 0, topApps: [] });
        const top = (stats.topApps || []).slice(0, 3).map((a) => `${a.app} ${a.minutes} मिनट`).join(', ');
        finishSingleReply(`आज कुल स्क्रीन टाइम ${stats.totalMinutes || 0} मिनट है${top ? '। सबसे ज़्यादा: ' + top : ''}।`, '📊');
        return;
      }

      // 1. Fast Intents (0 LLM, <0.7s)
      const fast = TOOLS.tryFastIntent(text, Android, {
        removeMemory(q) {
          const before = memory.length;
          memory = memory.filter((m) => !String(m).toLowerCase().includes(q.toLowerCase()));
          if (memory.length !== before) {
            saveJson('memory.json', memory);
            return true;
          }
          return false;
        },
        resetUi() {
          Android.snapshot('reset_ui');
          uiConfig = defaultUi();
          saveJson('ui.json', uiConfig);
          Android.log('ui_changed', JSON.stringify(uiConfig));
        }
      });

      if (fast && fast.handled) {
        finishSingleReply(fast.say, fast.emoji);
        return;
      }

      // 2. Normal / Smart LLM flow (with parallel Prefetch + SSE streaming sentence splitter)
      isBusy = true;
      setState('thinking');
      setEmoji(''); // lets orb alternate ⏳ and 🧠 every 700ms

      try {
        let prefetched = '';
        if (/(weather|mausam|मौसम|news|khabar|समाचार|wikipedia|who is|what is)/i.test(lower)) {
          // Short natural filler plays in parallel while prefetch runs
          Android.speak('हाँ, देखता हूँ।');
          prefetched = await TOOLS.prefetchIfNeeded(text, Android);
        }

        const dynCtx = {
          timeStr: `${TOOLS.naturalHinglishDate()} | ${TOOLS.naturalHinglishTime()}`,
          currentApp: Android.currentApp() || 'Jarvis',
          battery: Android.getBattery() || '',
          memory,
          prefetched,
          customPersona: config.customPersona || ''
        };

        const sysPrompt = PROVIDERS.buildChatSystemPrompt(dynCtx);
        const recentHistory = history.slice(-10);
        const messages = [...recentHistory, { role: 'user', content: text }];

        let spokenAny = false;
        let streamedSentences = [];
        const splitter = PROVIDERS.createSayStreamSplitter((sentence) => {
          spokenAny = true;
          streamedSentences.push(sentence);
          setState('speaking');
          Android.speak(sentence);
        });

        const llm = await PROVIDERS.callRole(Android, config, {
          role: 'chat_fast',
          systemPrompt: sysPrompt,
          messages,
          temperature: 0.9,
          jsonMode: true,
          stream: true,
          onDelta: (chunk) => splitter.push(chunk)
        });

        saveJson('config.json', config); // persist discovered models

        if (!llm.ok) {
          setState('error');
          setEmoji('⚠️');
          const errMsg = `⚠️ AI जवाब नहीं दे पाया: ${llm.error}`;
          Android.log('chat_assistant', errMsg);
          Android.speak('यार अभी AI सर्वर से कनेक्शन नहीं हो पाया, चैट में कारण लिखा है।');
          return;
        }

        const finished = splitter.finish();
        const parsed = PROVIDERS.extractJsonObject(llm.text) || { say: finished.say || PROVIDERS.sanitizeSpoken(llm.text), actions: [] };
        const finalSay = PROVIDERS.sanitizeSpoken(parsed.say || finished.say || '');

        if (finalSay) {
          Android.log('chat_assistant', finalSay);
          if (!spokenAny) {
            setState('speaking');
            Android.speak(finalSay);
          }
          history.push({ role: 'user', content: text });
          history.push({ role: 'assistant', content: finalSay });
          if (history.length > 20) history = history.slice(-20);
        }

        // Update memory
        if (Array.isArray(parsed.memory_add) && parsed.memory_add.length && trust === 'user') {
          for (const fact of parsed.memory_add) {
            if (fact && !memory.includes(fact)) memory.push(String(fact));
          }
          saveJson('memory.json', memory);
        }
        if (Array.isArray(parsed.memory_remove) && parsed.memory_remove.length && trust === 'user') {
          for (const rem of parsed.memory_remove) {
            memory = memory.filter((m) => !m.toLowerCase().includes(String(rem).toLowerCase()));
          }
          saveJson('memory.json', memory);
        }

        // Execute actions (enforcing untrusted-data firewall + emojis)
        const actions = Array.isArray(parsed.actions) ? parsed.actions : [];
        for (const act of actions) {
          if (!act || !act.type) continue;
          if (!TOOLS.isActionAllowedForSource(act.type, trust)) {
            Android.log('chat_assistant', `🛡️ Untrusted source blocked from running ${act.type}`);
            continue;
          }
          await executeAction(act);
        }
      } catch (e) {
        setState('error');
        setEmoji('⚠️');
        Android.log('error', String(e));
        Android.log('chat_assistant', `⚠️ Brain error: ${e}`);
      } finally {
        isBusy = false;
        setEmoji('');
        setState('idle');
      }
    }

    async function executeAction(act) {
      const type = String(act.type);
      const requireConfirm = !!(config.safety && config.safety.confirmRisky);

      if (type === 'open_app') {
        setEmoji('🚀');
        Android.openApp(String(act.app || act.name || ''));
      } else if (type === 'call') {
        setEmoji('📞');
        if (requireConfirm) {
          const ok = await askConfirmation(`${act.to || act.number} को कॉल लगाऊँ?`);
          if (!ok) return;
        }
        Android.makeCall(String(act.number || act.to || ''));
      } else if (type === 'sms') {
        setEmoji('💬');
        if (requireConfirm) {
          const ok = await askConfirmation(`${act.to} को SMS भेज दूँ: "${act.text}"?`);
          if (!ok) return;
        }
        Android.sendSms(String(act.to || ''), String(act.text || ''));
      } else if (type === 'whatsapp') {
        setEmoji('💬');
        if (requireConfirm) {
          const ok = await askConfirmation(`WhatsApp पर ${act.to} को भेज दूँ: "${act.text}"?`);
          if (!ok) return;
        }
        Android.openWhatsApp(String(act.to || ''), String(act.text || ''));
      } else if (type === 'alarm') {
        setEmoji('⏰');
        Android.setAlarm(Number(act.hour || 7), Number(act.minute || 0), String(act.label || 'Jarvis Alarm'));
      } else if (type === 'timer') {
        setEmoji('⏰');
        Android.setTimer(Number(act.seconds || 60), String(act.label || 'Jarvis Timer'));
      } else if (type === 'reminder') {
        setEmoji('⏰');
        const rem = { id: Date.now(), text: String(act.text || 'Reminder'), atMs: Number(act.atMs || (Date.now() + 600000)), repeat: act.repeat || '' };
        reminders.push(rem);
        saveJson('reminders.json', reminders);
        Android.scheduleReminder(rem.id, rem.atMs, rem.text);
      } else if (type === 'calendar_add') {
        setEmoji('⏰');
        Android.insertCalendar(String(act.title || 'Event'), Number(act.startMs || Date.now()), Number(act.endMs || (Date.now() + 3600000)));
      } else if (type === 'torch') {
        setEmoji('✅');
        Android.setTorch(act.on !== false);
      } else if (type === 'volume') {
        setEmoji('✅');
        Android.setVolume(Number(act.value != null ? act.value : 50));
      } else if (type === 'brightness') {
        setEmoji('✅');
        Android.setBrightness(Number(act.value != null ? act.value : 70));
      } else if (type === 'dnd') {
        setEmoji('🔔');
        Android.setDnd(act.on !== false);
      } else if (type === 'media') {
        setEmoji('🎵');
        Android.mediaKey(String(act.cmd || 'play'));
      } else if (type === 'agent_task') {
        const res = await TOOLS.runPhoneAgent(String(act.goal || ''), Android, config, askConfirmation);
        if (res.say) finishSingleReply(res.say, res.ok ? '✅' : '⚠️');
      } else if (type === 'code_write' || type === 'code_edit') {
        const res = await SKILLS.runCodeTask(Android, config, type === 'code_edit' ? 'edit' : 'write', act.prompt || act.task, !!act.paste);
        if (res.code) Android.log('chat_assistant', '```\n' + res.code + '\n```');
        if (res.say) Android.speak(res.say);
      } else if (type === 'video_edit_coach') {
        const res = await SKILLS.runVideoEditCoach(Android, config, act.prompt || act.request || '');
        if (res.notes) Android.log('chat_assistant', res.notes);
        if (res.say) Android.speak(res.say);
      } else if (type === 'yt_login') {
        setEmoji('▶️');
        Android.startYouTubeOAuth();
      } else if (type === 'yt_analytics') {
        const res = await SKILLS.runYouTubeAnalytics(Android, config, act.days || 7);
        saveJson('config.json', config);
        if (res.say) finishSingleReply(res.say, res.ok ? '▶️' : '⚠️');
      } else if (type === 'yt_comments') {
        const res = await SKILLS.runYouTubeComments(Android, config, act, askConfirmation);
        saveJson('config.json', config);
        if (res.say) finishSingleReply(res.say, res.ok ? '💬' : '⚠️');
      } else if (type === 'yt_growth') {
        const res = await SKILLS.runYouTubeGrowthCoach(Android, config, act.topic || '');
        saveJson('config.json', config);
        if (res.notes) Android.log('chat_assistant', res.notes);
        if (res.say) Android.speak(res.say);
      } else if (type === 'yt_publish') {
        const res = await SKILLS.runYouTubePublish(Android, config, act, askConfirmation);
        if (res.say) finishSingleReply(res.say, res.ok ? '▶️' : '⚠️');
      } else if (type === 'design_create' || type === 'design_edit') {
        const res = SKILLS.runThumbnailDesign(Android, act);
        if (res.say) finishSingleReply(res.say, res.ok ? '🎨' : '⚠️');
      } else if (type === 'meta_stats') {
        const res = await SKILLS.runMetaStats(Android, config);
        if (res.say) finishSingleReply(res.say, res.ok ? '📊' : '⚠️');
      } else if (type === 'github_modify') {
        const res = await SKILLS.runGitHubSelfModify(Android, config, act.request || '', askConfirmation, (s) => {
          Android.log('chat_assistant', s);
          Android.speak(s);
        });
        saveJson('config.json', config);
        if (res.apkUrl) Android.log('update_ready', res.apkUrl);
        if (res.say) finishSingleReply(res.say, res.ok ? '✅' : '⚠️');
      } else if (type === 'github_revert') {
        const res = await SKILLS.runGitHubRevertLast(Android, config, askConfirmation);
        if (res.say) finishSingleReply(res.say, res.ok ? '✅' : '⚠️');
      } else if (type === 'ui_update') {
        applyUiPatch(act);
      } else if (type === 'skill_save') {
        saveValidatedSkill(act.name, act.code);
      } else if (type === 'trigger_add') {
        triggers.push({
          id: `trg_${Date.now()}`,
          on: act.on || 'app_open',
          match: act.match || '',
          say: act.say || 'ध्यान दो!',
          minutes: Number(act.minutes || 0),
          cooldown_s: Number(act.cooldown_s || 300),
          emoji: act.emoji || '🚨',
          enabled: true
        });
        saveJson('triggers.json', triggers);
        Android.log('chat_assistant', `⚙ trigger added: ${act.on} (${act.match || 'any'})`);
      } else if (type === 'camera_vision') {
        setEmoji('👁️');
        Android.capturePhoto(String(act.question || 'Is photo me kya hai Hinglish me batao'));
      } else if (type === 'screen_vision') {
        setEmoji('👁️');
        Android.accessAction('system', '', 'screenshot', 0, 0);
      } else if (type === 'sos') {
        triggerSos();
      } else if (type === 'ask_ai') {
        setEmoji('🧠');
        const r = await PROVIDERS.callRole(Android, config, {
          role: 'code_strong',
          preferredProvider: act.provider || '',
          systemPrompt: 'Answer clearly in natural Hinglish. Return JSON: {"say":"reply"}',
          messages: [{ role: 'user', content: String(act.prompt || '') }],
          temperature: 0.7,
          jsonMode: true,
          stream: false
        });
        const j = PROVIDERS.extractJsonObject(r.text);
        finishSingleReply((j && j.say) || r.error || 'जवाब नहीं मिला।', '🧠');
      } else if (loadedSkills.has(type)) {
        try {
          await loadedSkills.get(type)(Android, { config, act, speak: (s) => Android.speak(s) });
        } catch (e) {
          Android.log('error', `Custom skill ${type} error: ${e}`);
        }
      }
    }

    function applyUiPatch(patch) {
      const hexRe = /^#[0-9a-fA-F]{6}$/;
      Android.snapshot('ui_update');
      const changed = [];
      if (patch.accent && hexRe.test(patch.accent)) { uiConfig.accent = patch.accent; changed.push(`accent = ${patch.accent}`); }
      if (patch.bg && hexRe.test(patch.bg)) { uiConfig.bg = patch.bg; changed.push(`bg = ${patch.bg}`); }
      if (patch.title) { uiConfig.title = String(patch.title).slice(0, 24); changed.push(`title = ${uiConfig.title}`); }
      if (patch.hueDeg != null) { uiConfig.hueDeg = Number(patch.hueDeg) % 360; changed.push(`orb_hue = ${uiConfig.hueDeg}`); }
      if (patch.fontSizeSp != null) { uiConfig.fontSizeSp = Math.max(11, Math.min(22, Number(patch.fontSizeSp))); changed.push(`font = ${uiConfig.fontSizeSp}sp`); }
      if (typeof patch.showChat === 'boolean') { uiConfig.showChat = patch.showChat; changed.push(`chat = ${patch.showChat}`); }
      if (patch.wakeWord) {
        config.wakeWord = String(patch.wakeWord).trim().toLowerCase();
        saveJson('config.json', config);
        Android.setWakeWord(config.wakeWord);
        changed.push(`wake = ${config.wakeWord}`);
      }
      saveJson('ui.json', uiConfig);
      Android.log('ui_changed', JSON.stringify(uiConfig));
      if (changed.length) Android.log('chat_assistant', `⚙ ${changed.join(', ')}`);
    }

    function saveValidatedSkill(name, code) {
      const safeName = String(name || 'custom').replace(/[^a-zA-Z0-9_-]/g, '').slice(0, 32);
      if (!safeName || !code) return;
      try {
        // Test-compile before saving
        const fn = new Function('Android', 'ctx', String(code));
        Android.snapshot(`skill_${safeName}`);
        Android.writeFile(`skills/${safeName}.js`, String(code));
        loadedSkills.set(safeName, fn);
        Android.log('chat_assistant', `⚙ skill saved & active: ${safeName}`);
      } catch (e) {
        Android.log('chat_assistant', `⚠️ Skill "${safeName}" syntax error, saved nahi kiya: ${e}`);
      }
    }

    function triggerSos() {
      setEmoji('🚨');
      const warn = 'SOS चालू हो रहा है — 6 सेकंड में लोकेशन के साथ SMS चला जाएगा। रोकने के लिए "कैंसिल" बोलो!';
      Android.log('chat_assistant', `🚨 ${warn}`);
      Android.speak(warn);
      sosTimer = setTimeout(() => {
        sosTimer = null;
        const loc = safeParse(Android.getLocation(), {});
        const link = loc.lat ? `https://maps.google.com/?q=${loc.lat},${loc.lon}` : 'Location unavailable';
        const contacts = (config.sos && config.sos.contacts) || [];
        if (!contacts.length) {
          Android.log('chat_assistant', '⚠️ SOS contacts Settings में सेट नहीं हैं।');
          return;
        }
        for (const num of contacts) {
          Android.sendSms(String(num), `EMERGENCY SOS from Jarvis! Location: ${link}`);
        }
        Android.log('chat_assistant', `🚨 SOS SMS ${contacts.length} कॉन्टैक्ट्स को भेज दिया गया।`);
      }, 6000);
    }

    function finishSingleReply(say, emoji) {
      if (emoji) setEmoji(emoji);
      if (say) {
        Android.log('chat_assistant', say);
        setState('speaking');
        Android.speak(say);
      }
    }

    // Incoming Device / Monitor Events (SMS, Calls, Notifications, Battery, Usage, Health)
    function handleDeviceEvent(eventType, payloadJson) {
      const payload = typeof payloadJson === 'string' ? safeParse(payloadJson, {}) : (payloadJson || {});

      // Find-My-Phone ring on SMS from trusted number
      if (eventType === 'sms') {
        const trusted = String((config.findPhone && config.findPhone.trustedNumber) || '').replace(/\D/g, '');
        const fromDigits = String(payload.sender || '').replace(/\D/g, '');
        if (trusted && fromDigits.endsWith(trusted.slice(-10)) && /(find|ring|kho gaya|बजाओ)/i.test(String(payload.body || ''))) {
          setEmoji('🚨');
          Android.ringFindPhone();
          return;
        }
        // Bank-SMS automatic expense logger
        const exp = TOOLS.parseBankExpenseSms(payload.sender, payload.body);
        if (exp) {
          const expenses = loadJson('expenses.json', []);
          expenses.push(exp);
          saveJson('expenses.json', expenses.slice(-300));
          Android.log('activity', `Expense logged: ₹${exp.amount} (${exp.type}) at ${exp.merchant}`);
        }
      }

      // Evaluate user & default trigger rules
      triggerEngine.evaluate(eventType, payload);
    }

    // Lightweight 60s Monitor Tick: usage limits, battery/temp health, doomscroll, free-time curiosity
    function handleMonitorTick(snapshotJson) {
      const snap = typeof snapshotJson === 'string' ? safeParse(snapshotJson, {}) : (snapshotJson || {});
      const mon = config.monitor || {};
      const quiet = isQuietHours();

      function emitMonitorAlert(key, emoji, msg, throttleMin) {
        const now = Date.now();
        const prev = alertThrottle.get(key) || 0;
        if (now - prev < (throttleMin || 20) * 60000) return;
        alertThrottle.set(key, now);
        Android.log('activity', `${emoji} ${msg}`);
        Android.log('chat_assistant', `${emoji} ${msg}`);
        if (!quiet && !isBusy && mon.speakAlerts !== false && !snap.inCall) {
          queueSpeak(msg, emoji);
        }
      }

      // Battery & Thermal Health
      if (typeof snap.batteryPct === 'number' && snap.batteryPct > 0 && snap.batteryPct <= (mon.batteryLowPct || 18) && !snap.charging) {
        emitMonitorAlert('batt_low', '🔋', `बैटरी ${snap.batteryPct}% बची है यार, चार्जर लगा ले।`, 25);
      }
      if (snap.charging && snap.batteryPct === 100) {
        emitMonitorAlert('batt_full', '🔋', 'फोन 100 प्रतिशत चार्ज हो गया है, चार्जर हटा सकते हो।', 60);
      }
      if (typeof snap.tempC === 'number' && snap.tempC >= (mon.overheatTempC || 42)) {
        emitMonitorAlert('overheat', '🚨', `फोन ज़्यादा गर्म हो रहा है (${snap.tempC.toFixed(1)}°C), थोड़ा आराम दे दो।`, 15);
      }
      if (typeof snap.freeStorageGb === 'number' && snap.freeStorageGb < 2.0) {
        emitMonitorAlert('storage_low', '🚨', `स्टोरेज कम बचा है, सिर्फ ${snap.freeStorageGb.toFixed(1)} GB खाली है।`, 180);
      }

      // Usage limits & doomscroll detection
      const appLimits = mon.appLimits || {};
      if (Array.isArray(snap.topApps)) {
        for (const a of snap.topApps) {
          const limit = appLimits[a.app];
          if (limit && a.minutes >= limit) {
            emitMonitorAlert(`limit_${a.app}`, '🚨', `${a.app} आज ${a.minutes} मिनट चल चुका है — तुम्हारी ${limit} मिनट की लिमिट पूरी हो गई।`, 30);
          }
        }
      }
      if (snap.continuousMinutes && mon.breakEveryMin && snap.continuousMinutes >= mon.breakEveryMin) {
        emitMonitorAlert('break_rem', '🚨', `लगातार ${snap.continuousMinutes} मिनट से स्क्रीन देख रहे हो, 2 मिनट आँखों को आराम दो।`, mon.breakEveryMin);
      }

      // Free-time curiosity question (idle 30+ min, 09:00-22:00, max 3/day)
      const cur = config.curiosity || {};
      const hr = new Date().getHours();
      if (cur.enabled && !isBusy && !snap.inCall && hr >= 9 && hr < 22) {
        if (curiosityState.date !== todayStr()) curiosityState = { date: todayStr(), count: 0 };
        const idleMin = (Date.now() - lastUserInteraction) / 60000;
        if (idleMin >= (cur.idleMinutes || 30) && curiosityState.count < (cur.maxPerDay || 3)) {
          const pool = [
            'वैसे यार, आजकल तुम किस नए प्रोजेक्ट या आइडिया पे ज़्यादा काम कर रहे हो?',
            'अरे एक बात बताओ, खाली टाइम में तुम्हें क्या देखना या सुनना सबसे ज़्यादा पसंद है?',
            'तुम्हारा दिन का सबसे प्रोडक्टिव टाइम कौन सा होता है — सुबह या रात?'
          ];
          const q = pool[curiosityState.count % pool.length];
          curiosityState.count += 1;
          lastUserInteraction = Date.now();
          queueSpeak(q, '✨');
        }
      }
    }

    function safeParse(str, fb) {
      try { return JSON.parse(str); } catch (_) { return fb; }
    }

    loadCustomSkills();

    return {
      handleUserText,
      handleDeviceEvent,
      handleMonitorTick,
      reloadFromDisk,
      discoverModels: (force) => PROVIDERS.discoverModels(Android, config, !!force).then((d) => {
        saveJson('config.json', config);
        Android.log('models_updated', JSON.stringify(d));
        return d;
      }),
      getConfig: () => config,
      getMemory: () => memory
    };
  }

  // Auto-init inside Android WebView
  if (typeof window !== 'undefined' && typeof window.Android !== 'undefined') {
    const brain = createBrain(window.Android);
    window.JarvisBrain = brain;
    window.onSpeech = (text) => brain.handleUserText(text, 'user');
    window.onDeviceEvent = (type, json) => brain.handleDeviceEvent(type, json);
    window.onMonitorTick = (json) => brain.handleMonitorTick(json);
    window.onConfigReload = () => brain.reloadFromDisk();
    window.onDiscoverModels = (force) => brain.discoverModels(!!force);
    window.onOAuthCode = async (code) => {
      const cfg = brain.getConfig();
      const yt = cfg.youtube || {};
      const body = `code=${encodeURIComponent(code)}&client_id=${encodeURIComponent(yt.clientId || '')}&client_secret=${encodeURIComponent(yt.clientSecret || '')}&redirect_uri=${encodeURIComponent('http://127.0.0.1:8765')}&grant_type=authorization_code`;
      const r = await PROVIDERS.httpAsync(window.Android, {
        method: 'POST',
        url: 'https://oauth2.googleapis.com/token',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
        body
      });
      const j = PROVIDERS.extractJsonObject(r.body);
      if (r.ok && j && j.access_token) {
        yt.accessToken = j.access_token;
        if (j.refresh_token) yt.refreshToken = j.refresh_token;
        yt.expiresAt = Date.now() + ((Number(j.expires_in) || 3500) * 1000);
        cfg.youtube = yt;
        window.Android.writeFile('config.json', JSON.stringify(cfg, null, 2));
        window.Android.log('chat_assistant', '✅ YouTube लॉगिन सफल! अब "pichhle hafte ka report" बोल के देखो।');
        window.Android.speak('YouTube लॉगिन हो गया यार! अब जब चाहो एनालिटिक्स पूछ लो।');
      } else {
        window.Android.log('chat_assistant', `⚠️ YouTube token exchange failed: ${r.body || r.error}`);
      }
    };
    window.onPhotoResult = async (base64Img, question) => {
      const cfg = brain.getConfig();
      window.Android.log('emoji', '👁️');
      const r = await PROVIDERS.callRole(window.Android, cfg, {
        role: 'vision',
        systemPrompt: 'Describe or answer about this photo in 1-2 short natural Hinglish sentences. Return JSON: {"say":"reply"}',
        messages: [{ role: 'user', content: question || 'Is photo me kya hai?', imageBase64: base64Img }],
        temperature: 0.5,
        jsonMode: true,
        stream: false
      });
      const j = PROVIDERS.extractJsonObject(r.text);
      const say = (j && j.say) || r.error || 'फोटो समझने में दिक्कत आई।';
      window.Android.log('chat_assistant', say);
      window.Android.speak(say);
    };
    window.Android.log('brain_ready', 'ok');
  }

  globalScope.createJarvisBrain = createBrain;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = { createJarvisBrain: createBrain };
  }
})(typeof window !== 'undefined' ? window : globalThis);
