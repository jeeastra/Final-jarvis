// Jarvis Fast Intents, Prefetch (Weather/News/Wiki), Accessibility Agent Loop & Trigger Engine
(function (globalScope) {
  const PROVIDERS = globalScope.JarvisProviders || (typeof require === 'function' ? require('./brain_providers.js') : null);

  const HINDI_DAYS = ['रविवार', 'सोमवार', 'मंगलवार', 'बुधवार', 'गुरुवार', 'शुक्रवार', 'शनिवार'];
  const HINDI_MONTHS = ['जनवरी', 'फ़रवरी', 'मार्च', 'अप्रैल', 'मई', 'जून', 'जुलाई', 'अगस्त', 'सितंबर', 'अक्टूबर', 'नवंबर', 'दिसंबर'];

  function naturalHinglishTime(date) {
    const d = date || new Date();
    let h = d.getHours();
    const m = d.getMinutes();
    const period = h < 5 ? 'रात के' : h < 12 ? 'सुबह के' : h < 17 ? 'दोपहर के' : h < 20 ? 'शाम के' : 'रात के';
    h = h % 12 || 12;
    if (m === 0) return `अभी ${period} ठीक ${h} बजे हैं`;
    if (m === 15) return `अभी ${period} सवा ${h} बजे हैं`;
    if (m === 30) return `अभी ${period} साढ़े ${h} बजे हैं`;
    if (m === 45) return `अभी ${period} पौने ${(h % 12) + 1} बजे हैं`;
    return `अभी ${period} ${h} बजकर ${m} मिनट हुए हैं`;
  }

  function naturalHinglishDate(date) {
    const d = date || new Date();
    return `आज ${HINDI_DAYS[d.getDay()]} है, ${d.getDate()} ${HINDI_MONTHS[d.getMonth()]} ${d.getFullYear()}`;
  }

  // Zero-LLM Fast Intents (<0.7s target)
  function tryFastIntent(text, Android, ctx) {
    const raw = String(text || '').trim();
    const t = raw.toLowerCase();
    if (!t) return null;

    // Greetings
    if (/^(hi|hello|hey|namaste|नमस्ते|हाय|हेलो|aur bhai|kya haal|कैसे हो|kaise ho)[\s!?.]*$/i.test(t)) {
      const replies = [
        'अरे हाँ यार, बोल क्या सीन है!',
        'हेलो बॉस, सब बढ़िया — बता क्या करना है।',
        'हाँ यार, सुन रहा हूँ — बोल!'
      ];
      return { handled: true, emoji: '✨', say: replies[Math.floor(Math.random() * replies.length)] };
    }

    // Time
    if (/(kitne baje|kya time|time kya|समय क्या|कितने बजे|what time|current time)/i.test(t)) {
      return { handled: true, emoji: '⏰', say: naturalHinglishTime(new Date()) + '।' };
    }

    // Date / Day
    if (/(aaj kaun sa din|aaj kya date|aaj ki tarikh|today.*date|what day|आज कौन सा दिन|आज की तारीख)/i.test(t)) {
      return { handled: true, emoji: '⏰', say: naturalHinglishDate(new Date()) + '।' };
    }

    // Battery
    if (/(battery|बैटरी|charge kitna|चार्ज कितना)/i.test(t) && !/(limit|alert|threshold)/i.test(t)) {
      let info = { level: -1, charging: false, tempC: 0 };
      try { info = JSON.parse(Android.getBattery() || '{}'); } catch (_) {}
      const pct = info.level >= 0 ? `${info.level} प्रतिशत` : 'पता नहीं चल पा रही';
      const chg = info.charging ? 'और फोन चार्ज हो रहा है' : 'और अभी चार्जिंग पे नहीं है';
      const tmp = info.tempC > 0 ? `, तापमान ${Number(info.tempC).toFixed(1)} डिग्री है` : '';
      return { handled: true, emoji: '🔋', say: `बैटरी ${pct} है ${chg}${tmp}।` };
    }

    // Which app is open / home screen? (Never guess — read live Accessibility state)
    if (/(kaun sa app khula|which app is open|am i on home|home screen pe|कौन सा ऐप खुला|कहाँ हूँ मैं)/i.test(t)) {
      const app = String(Android.currentApp() || 'UNKNOWN');
      if (app === 'HOME SCREEN') {
        return { handled: true, emoji: '🤖', say: 'अभी तुम होम स्क्रीन पर हो।' };
      }
      return { handled: true, emoji: '🤖', say: `अभी स्क्रीन पर ${app} खुला हुआ है।` };
    }

    // Notifications read-out
    if (/(notifications? padho|read notifications?|नोटिफिकेशन पढ़ो|कोई नोटिफिकेशन)/i.test(t)) {
      let list = [];
      try { list = JSON.parse(Android.getNotifications() || '[]'); } catch (_) {}
      if (!list.length) {
        return { handled: true, emoji: '🔔', say: 'अभी कोई नई नोटिफिकेशन नहीं है।' };
      }
      const top = list.slice(0, 4).map((n) => `${n.app}: ${n.title}${n.text ? ' - ' + n.text.slice(0, 60) : ''}`).join('। ');
      return { handled: true, emoji: '🔔', say: `कुल ${list.length} नोटिफिकेशन हैं। ${top}` };
    }

    // Dismiss all notifications
    if (/(dismiss all notifications|sab notification hata|नोटिफिकेशन साफ)/i.test(t)) {
      Android.dismissNotifications();
      return { handled: true, emoji: '🔔', say: 'सारी नोटिफिकेशन क्लियर कर दीं।' };
    }

    // Torch / Flashlight
    if (/(torch|flashlight|टॉर्च|फ्लैशलाइट)/i.test(t)) {
      const on = !/(off|band|बंद)/i.test(t);
      Android.setTorch(on);
      return { handled: true, emoji: '✅', say: on ? 'टॉर्च ऑन कर दी।' : 'टॉर्च बंद कर दी।' };
    }

    // Volume
    if (/(volume|आवाज़|आवाज)/i.test(t) && /(badha|kam|mute|full|up|down|बढ़ा|कम|\d+)/i.test(t)) {
      const m = t.match(/(\d+)/);
      if (m) {
        const pct = Math.max(0, Math.min(100, Number(m[1])));
        Android.setVolume(pct);
        return { handled: true, emoji: '✅', say: `वॉल्यूम ${pct} प्रतिशत सेट कर दिया।` };
      }
      if (/(mute|zero|बंद)/i.test(t)) { Android.setVolume(0); return { handled: true, emoji: '✅', say: 'वॉल्यूम म्यूट कर दिया।' }; }
      if (/(full|max|100)/i.test(t)) { Android.setVolume(100); return { handled: true, emoji: '✅', say: 'वॉल्यूम फुल कर दिया।' }; }
      if (/(kam|down|नीचे|कम)/i.test(t)) { Android.setVolume(-10); return { handled: true, emoji: '✅', say: 'वॉल्यूम थोड़ा कम कर दिया।' }; }
      Android.setVolume(-1); // step up
      return { handled: true, emoji: '✅', say: 'वॉल्यूम बढ़ा दिया।' };
    }

    // Brightness
    if (/(brightness|चमक|रोशनी)/i.test(t) && /(badha|kam|full|low|high|\d+)/i.test(t)) {
      const m = t.match(/(\d+)/);
      const val = m ? Math.max(5, Math.min(100, Number(m[1]))) : /(kam|low|कम)/i.test(t) ? 25 : 85;
      Android.setBrightness(val);
      return { handled: true, emoji: '✅', say: `ब्राइटनेस ${val} प्रतिशत कर दी।` };
    }

    // Back / Home / Recents
    if (/^(back jao|go back|पीछे जाओ|वापस जाओ)$/i.test(t)) {
      Android.accessAction('back', '', '', 0, 0);
      return { handled: true, emoji: '🤖', say: 'ठीक है, पीछे आ गया।' };
    }
    if (/^(home screen|go home|होम पर जाओ|होम स्क्रीन)$/i.test(t)) {
      Android.accessAction('home', '', '', 0, 0);
      return { handled: true, emoji: '🤖', say: 'होम स्क्रीन पर आ गया।' };
    }

    // Media controls
    if (/(next song|agla gana|अगला गाना|next track)/i.test(t)) {
      Android.mediaKey('next');
      return { handled: true, emoji: '🎵', say: 'अगला गाना लगा दिया।' };
    }
    if (/(previous song|pichla gana|पिछला गाना)/i.test(t)) {
      Android.mediaKey('prev');
      return { handled: true, emoji: '🎵', say: 'पिछला गाना लगा दिया।' };
    }
    if (/(pause music|gaana roko|music pause|गाना रोको|गाना बंद)/i.test(t)) {
      Android.mediaKey('pause');
      return { handled: true, emoji: '🎵', say: 'म्यूज़िक पॉज़ कर दिया।' };
    }
    if (/(play music|gaana chalao|resume music|गाना चलाओ)/i.test(t)) {
      Android.mediaKey('play');
      return { handled: true, emoji: '🎵', say: 'म्यूज़िक चालू कर दिया।' };
    }

    // Open app ("WhatsApp kholo", "open YouTube", "Instagram खोलो")
    const openMatch = raw.match(/^(?:open|launch|start|खोलो|खोल)\s+(.+)$/i) || raw.match(/^(.+?)\s+(?:kholo|khol do|open karo|खोलो|खोल दो)$/i);
    if (openMatch && openMatch[1] && openMatch[1].length <= 36 && !/(settings.*change|file|link)/i.test(openMatch[1])) {
      const target = openMatch[1].trim();
      const ok = Android.openApp(target);
      return {
        handled: true,
        emoji: '🚀',
        say: ok ? `${target} खोल दिया।` : `${target} फोन में नहीं मिला या खोलने में दिक्कत आई।`
      };
    }

    // Forget memory ("bhool jao ...")
    const forgetMatch = raw.match(/(?:bhool jao|forget|भूल जाओ)\s+(.+)/i);
    if (forgetMatch && ctx && ctx.removeMemory) {
      const removed = ctx.removeMemory(forgetMatch[1].trim());
      return {
        handled: true,
        emoji: '✅',
        say: removed ? 'ठीक है यार, वो बात मेमोरी से हटा दी।' : 'ऐसी कोई बात मेमोरी में नहीं मिली।'
      };
    }

    // Reset UI / Undo
    if (/(reset ui|ui reset|डिज़ाइन रीसेट)/i.test(t) && ctx && ctx.resetUi) {
      ctx.resetUi();
      return { handled: true, emoji: '🎨', say: 'UI डिफ़ॉल्ट ऑरेंज थीम पर रीसेट कर दिया।' };
    }

    return null;
  }

  // Prefetch Weather / News / Wikipedia BEFORE LLM call so only 1 LLM round-trip is needed
  async function prefetchIfNeeded(text, Android) {
    const t = String(text || '').toLowerCase();
    const out = [];

    if (/(weather|mausam|मौसम|barish|तापमान|temperature)/i.test(t)) {
      Android.log('emoji', '🌦️');
      try {
        let lat = 28.6139, lon = 77.2090, place = 'Delhi';
        const locRaw = Android.getLocation();
        if (locRaw) {
          const loc = JSON.parse(locRaw);
          if (loc && loc.lat && loc.lon) { lat = loc.lat; lon = loc.lon; place = loc.city || 'your location'; }
        }
        const cityMatch = text.match(/(?:in|me|में|का)\s+([A-Za-z][A-Za-z\s]{2,20})/i);
        if (cityMatch && cityMatch[1]) {
          const geo = await PROVIDERS.httpAsync(Android, {
            url: `https://geocoding-api.open-meteo.com/v1/search?name=${encodeURIComponent(cityMatch[1].trim())}&count=1`
          });
          const gj = PROVIDERS.extractJsonObject(geo.body);
          if (gj && gj.results && gj.results[0]) {
            lat = gj.results[0].latitude;
            lon = gj.results[0].longitude;
            place = gj.results[0].name;
          }
        }
        const w = await PROVIDERS.httpAsync(Android, {
          url: `https://api.open-meteo.com/v1/forecast?latitude=${lat}&longitude=${lon}&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=2`
        });
        const wj = PROVIDERS.extractJsonObject(w.body);
        if (wj && wj.current) {
          out.push(`Weather (${place}): ${wj.current.temperature_2m}°C, humidity ${wj.current.relative_humidity_2m}%, wind ${wj.current.wind_speed_10m} km/h, max ${wj.daily && wj.daily.temperature_2m_max[0]}°C, rain chance ${wj.daily && wj.daily.precipitation_probability_max[0]}%.`);
        }
      } catch (e) {
        out.push(`Weather fetch error: ${e}`);
      }
    }

    if (/(news|khabar|समाचार|headlines|ताज़ा खबर)/i.test(t)) {
      Android.log('emoji', '📰');
      try {
        const nr = await PROVIDERS.httpAsync(Android, {
          url: 'https://news.google.com/rss?hl=hi&gl=IN&ceid=IN:hi'
        });
        if (nr.ok && nr.body) {
          const titles = [];
          const re = /<item>[\s\S]*?<title>(?:<!\[CDATA\[)?([\s\S]*?)(?:\]\]>)?<\/title>/gi;
          let m;
          while ((m = re.exec(nr.body)) !== null && titles.length < 5) {
            titles.push(m[1].replace(/<[^>]+>/g, '').trim());
          }
          if (titles.length) out.push(`Top Google News headlines: ${titles.join(' | ')}`);
        }
      } catch (_) {}
    }

    if (/(wikipedia|wiki|कौन है|who is|what is|क्या होता है)/i.test(t) && out.length === 0) {
      Android.log('emoji', '🔍');
      try {
        const q = text.replace(/(wikipedia|wiki|who is|what is|बताओ|batao|kya hai|kaun hai)/gi, '').trim();
        if (q.length >= 2) {
          const wr = await PROVIDERS.httpAsync(Android, {
            url: `https://en.wikipedia.org/api/rest_v1/page/summary/${encodeURIComponent(q.replace(/\s+/g, '_'))}`
          });
          const wj = PROVIDERS.extractJsonObject(wr.body);
          if (wj && wj.extract) {
            out.push(`Wikipedia (${wj.title}): ${wj.extract.slice(0, 420)}`);
          }
        }
      } catch (_) {}
    }

    return out.join('\n');
  }

  // Accessibility Phone-Control Agent Loop (numbered UI tree, temp 0.2, settle wait, loop detection, safety guard)
  async function runPhoneAgent(goal, Android, config, confirmFn) {
    const maxSteps = (config.agent && config.agent.maxSteps) || 14;
    const maxMs = ((config.agent && config.agent.maxSeconds) || 150) * 1000;
    const started = Date.now();
    const recentActions = [];

    Android.log('emoji', '🤖');
    const firstScreen = safeReadScreen(Android);
    if (firstScreen.locked) {
      return { ok: false, say: 'फोन लॉक है यार, पहले अनलॉक कर दो फिर मैं स्क्रीन कंट्रोल कर पाऊँगा।' };
    }

    for (let step = 1; step <= maxSteps; step++) {
      if (Date.now() - started > maxMs) {
        return { ok: false, say: 'काफी टाइम हो गया, मैंने ऑटोमेशन यहीं रोक दिया।' };
      }

      const screen = safeReadScreen(Android);
      if (screen.locked) {
        return { ok: false, say: 'स्क्रीन लॉक हो गई, कंट्रोल रुक गया।' };
      }

      const agentPrompt = [
        'You are an Android Accessibility Phone Control Agent. Return ONLY ONE JSON step:',
        '{"done":false,"say":"","action":"tap|type|enter|scroll|back|home|open_app|url|wait|tap_xy|drag|long_press|system","id":0,"text":"","x":0.5,"y":0.5,"x2":0.5,"y2":0.2,"dir":"down|up","risky":false}',
        'Rules:',
        '- NEVER type passwords, PINs, CVV, or OTPs. If asked, return {"done":true,"say":"मैं पासवर्ड या OTP टाइप नहीं करता।"}',
        '- Set risky=true BEFORE any final send, post, pay, delete, order, or confirm purchase tap.',
        '- Use tap_xy (normalized 0..1) if node tree is empty.',
        '- When goal is achieved, return {"done":true,"say":"short Hinglish confirmation"}.',
        `Goal: ${goal}`,
        `Step ${step}/${maxSteps} | Current app: ${screen.app}`,
        `Visible elements:\n${screen.tree || '(empty tree)'}`
      ].join('\n');

      const llm = await PROVIDERS.callRole(Android, config, {
        role: 'agent',
        systemPrompt: 'Android UI automation planner. Strict JSON only.',
        messages: [{ role: 'user', content: agentPrompt }],
        temperature: 0.2,
        jsonMode: true,
        stream: false
      });

      if (!llm.ok) {
        return { ok: false, say: `एजेंट मॉडल से जवाब नहीं मिला: ${llm.error}` };
      }
      const plan = PROVIDERS.extractJsonObject(llm.text);
      if (!plan) {
        return { ok: false, say: 'स्क्रीन प्लान समझने में दिक्कत आई, कंट्रोल रोक दिया।' };
      }
      if (plan.done) {
        Android.log('emoji', '✅');
        return { ok: true, say: plan.say || 'हो गया यार!' };
      }

      // Password / OTP safeguard
      if (plan.action === 'type' && /(password|passcode|otp|cvv|pin)/i.test(String(plan.text || '') + ' ' + String(screen.tree || ''))) {
        if (/(password|otp|pin)/i.test(String(goal))) {
          return { ok: false, say: 'सुरक्षा के लिए मैं पासवर्ड या OTP खुद टाइप नहीं करता।' };
        }
      }

      // Risky final action confirmation gate
      if (plan.risky && typeof confirmFn === 'function') {
        const approved = await confirmFn(`क्या मैं ये फाइनल स्टेप कर दूँ: ${plan.action} ${plan.text || ''}?`);
        if (!approved) {
          return { ok: false, say: 'ठीक है, कैंसिल कर दिया।' };
        }
      }

      // Loop detection (same action 3 times -> stop)
      const sig = `${plan.action}:${plan.id || ''}:${plan.text || ''}:${plan.x || ''}:${plan.y || ''}`;
      recentActions.push(sig);
      if (recentActions.length >= 3 && recentActions.slice(-3).every((s) => s === sig)) {
        Android.log('emoji', '⚠️');
        return { ok: false, say: 'एक ही स्टेप बार-बार रिपीट हो रहा था, इसलिए मैंने कंट्रोल रोक दिया।' };
      }

      // Set action-specific emoji
      if (plan.action === 'tap' || plan.action === 'tap_xy' || plan.action === 'long_press') Android.log('emoji', '👆');
      else if (plan.action === 'type' || plan.action === 'enter') Android.log('emoji', '⌨️');
      else if (plan.action === 'scroll' || plan.action === 'drag') Android.log('emoji', '📜');
      else if (plan.action === 'open_app') Android.log('emoji', '🚀');

      if (plan.action === 'open_app') {
        Android.openApp(String(plan.text || ''));
      } else if (plan.action === 'url') {
        Android.openUrl(String(plan.text || ''));
      } else if (plan.action === 'wait') {
        await sleep(Math.min(5000, (Number(plan.id) || 1) * 1000));
      } else {
        Android.accessAction(
          String(plan.action || 'tap'),
          String(plan.id != null ? plan.id : ''),
          String(plan.text || plan.dir || ''),
          Number(plan.x || 0),
          Number(plan.y || 0)
        );
      }

      // Wait for screen to settle (2 identical reads, max ~5s)
      await waitForScreenSettle(Android, 5000);
    }

    return { ok: true, say: 'मैक्सिमम स्टेप्स पूरे हो गए, स्क्रीन चेक कर लो।' };
  }

  function safeReadScreen(Android) {
    try {
      const raw = Android.readScreen();
      const parsed = JSON.parse(raw || '{}');
      return {
        locked: !!parsed.locked,
        app: parsed.app || Android.currentApp() || 'UNKNOWN',
        tree: parsed.tree || ''
      };
    } catch (_) {
      return { locked: false, app: 'UNKNOWN', tree: '' };
    }
  }

  async function waitForScreenSettle(Android, maxWaitMs) {
    const start = Date.now();
    let prev = '';
    while (Date.now() - start < maxWaitMs) {
      await sleep(450);
      const cur = safeReadScreen(Android).tree;
      if (cur && cur === prev) return;
      prev = cur;
    }
  }

  function sleep(ms) {
    return new Promise((r) => setTimeout(r, ms));
  }

  // Trigger Engine: evaluates rules {id, on, match, say, actions, prompt, minutes, cooldown_s, at}
  function createTriggerEngine(getTriggers, onFire) {
    const lastFired = new Map();

    function evaluate(eventType, payload) {
      const triggers = getTriggers() || [];
      const now = Date.now();
      const fired = [];
      const textBlob = JSON.stringify(payload || {}).toLowerCase();

      for (const rule of triggers) {
        if (!rule || rule.enabled === false) continue;
        if (rule.on !== eventType) continue;
        if (rule.match) {
          const m = String(rule.match).toLowerCase();
          if (!textBlob.includes(m)) continue;
        }
        if (rule.minutes && payload && typeof payload.minutes === 'number') {
          if (payload.minutes < rule.minutes) continue;
        }
        const cdMs = (Number(rule.cooldown_s) || 120) * 1000;
        const key = rule.id || `${rule.on}:${rule.match || '*'}`;
        if ((now - (lastFired.get(key) || 0)) < cdMs) continue;
        lastFired.set(key, now);
        fired.push(rule);
        if (typeof onFire === 'function') onFire(rule, payload);
      }
      return fired;
    }

    return { evaluate };
  }

  // Bank-SMS expense extractor
  function parseBankExpenseSms(sender, body) {
    const text = String(body || '');
    if (!/(debited|spent|paid|withdrawn|txn|upi|debited by|rs\.?|inr)/i.test(text)) return null;
    const amtMatch = text.match(/(?:rs\.?|inr|₹)\s*([0-9,]+(?:\.[0-9]{1,2})?)/i);
    if (!amtMatch) return null;
    const amount = parseFloat(amtMatch[1].replace(/,/g, ''));
    if (isNaN(amount) || amount <= 0) return null;
    const merchantMatch = text.match(/(?:at|to|towards|vpa)\s+([A-Za-z0-9@._\-\s]{2,28})/i);
    return {
      amount,
      type: /(credited|received|refund)/i.test(text) ? 'credit' : 'debit',
      merchant: merchantMatch ? merchantMatch[1].trim() : sender || 'Bank',
      time: new Date().toISOString(),
      raw: text.slice(0, 140)
    };
  }

  // Untrusted-Data Firewall: SMS, Notifications, Web pages can NEVER alter config/safety/GitHub
  const BLOCKED_UNTRUSTED_ACTIONS = new Set([
    'github_modify', 'github_revert', 'ui_update', 'skill_save',
    'trigger_add', 'sms', 'call', 'whatsapp', 'sos', 'yt_publish'
  ]);

  function isActionAllowedForSource(actionType, sourceTrust) {
    if (sourceTrust === 'untrusted' && BLOCKED_UNTRUSTED_ACTIONS.has(actionType)) {
      return false;
    }
    return true;
  }

  const exported = {
    naturalHinglishTime,
    naturalHinglishDate,
    tryFastIntent,
    prefetchIfNeeded,
    runPhoneAgent,
    createTriggerEngine,
    parseBankExpenseSms,
    isActionAllowedForSource
  };

  globalScope.JarvisTools = exported;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = exported;
  }
})(typeof window !== 'undefined' ? window : globalThis);
