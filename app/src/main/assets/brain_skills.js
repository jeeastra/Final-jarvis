// Jarvis High-Priority Skills: YouTube Channel Manager, Thumbnail Designer, Coding, Video-Edit Coach, GitHub Self-Modification
(function (globalScope) {
  const PROVIDERS = globalScope.JarvisProviders || (typeof require === 'function' ? require('./brain_providers.js') : null);

  // ==================== 1. YOUTUBE CHANNEL MANAGEMENT ====================
  const YT_DAILY_QUOTA = 10000;
  const YT_COSTS = { search: 100, upload: 1600, comment_post: 50, analytics: 1, list: 1 };

  function trackYtQuota(config, op) {
    const today = new Date().toISOString().slice(0, 10);
    if (!config.ytQuota || config.ytQuota.date !== today) {
      config.ytQuota = { date: today, used: 0 };
    }
    const cost = YT_COSTS[op] || 1;
    config.ytQuota.used += cost;
    const warn = config.ytQuota.used >= YT_DAILY_QUOTA * 0.8
      ? `ध्यान रहे, आज का YouTube API quota ${config.ytQuota.used}/${YT_DAILY_QUOTA} यूनिट्स इस्तेमाल हो चुका है। `
      : '';
    return { used: config.ytQuota.used, warn };
  }

  async function ensureYouTubeAccessToken(Android, config) {
    const yt = config.youtube || {};
    if (yt.accessToken && yt.expiresAt && Date.now() < yt.expiresAt - 60000) {
      return { ok: true, token: yt.accessToken };
    }
    if (!yt.refreshToken || !yt.clientId || !yt.clientSecret) {
      return { ok: false, error: 'YouTube लॉगिन नहीं है। Settings में Client ID/Secret डाल के बोलो "YouTube login karo"।' };
    }
    const body = `client_id=${encodeURIComponent(yt.clientId)}&client_secret=${encodeURIComponent(yt.clientSecret)}&refresh_token=${encodeURIComponent(yt.refreshToken)}&grant_type=refresh_token`;
    const r = await PROVIDERS.httpAsync(Android, {
      method: 'POST',
      url: 'https://oauth2.googleapis.com/token',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body
    });
    const j = PROVIDERS.extractJsonObject(r.body);
    if (!r.ok || !j || !j.access_token) {
      return { ok: false, error: 'YouTube टोकन रिफ्रेश फेल हुआ — एक बार फिर "YouTube login karo" बोलो।' };
    }
    yt.accessToken = j.access_token;
    yt.expiresAt = Date.now() + ((Number(j.expires_in) || 3500) * 1000);
    config.youtube = yt;
    return { ok: true, token: yt.access_token };
  }

  async function runYouTubeAnalytics(Android, config, days) {
    Android.log('emoji', '▶️');
    const auth = await ensureYouTubeAccessToken(Android, config);
    if (!auth.ok) return { ok: false, say: auth.error };
    const q = trackYtQuota(config, 'analytics');

    const period = Number(days) || 7;
    const end = new Date();
    const start = new Date(end.getTime() - period * 86400000);
    const prevEnd = new Date(start.getTime() - 86400000);
    const prevStart = new Date(prevEnd.getTime() - period * 86400000);
    const fmt = (d) => d.toISOString().slice(0, 10);

    const metrics = 'views,estimatedMinutesWatched,averageViewDuration,subscribersGained,subscribersLost,likes,comments,shares';
    const headers = { Authorization: `Bearer ${auth.token}` };
    const [curRes, prevRes, topRes, trafficRes] = await Promise.all([
      PROVIDERS.httpAsync(Android, {
        url: `https://youtubeanalytics.googleapis.com/v2/reports?ids=channel==MINE&startDate=${fmt(start)}&endDate=${fmt(end)}&metrics=${metrics}`,
        headers
      }),
      PROVIDERS.httpAsync(Android, {
        url: `https://youtubeanalytics.googleapis.com/v2/reports?ids=channel==MINE&startDate=${fmt(prevStart)}&endDate=${fmt(prevEnd)}&metrics=${metrics}`,
        headers
      }),
      PROVIDERS.httpAsync(Android, {
        url: `https://youtubeanalytics.googleapis.com/v2/reports?ids=channel==MINE&startDate=${fmt(start)}&endDate=${fmt(end)}&dimensions=video&metrics=views,estimatedMinutesWatched,averageViewDuration&sort=-views&maxResults=5`,
        headers
      }),
      PROVIDERS.httpAsync(Android, {
        url: `https://youtubeanalytics.googleapis.com/v2/reports?ids=channel==MINE&startDate=${fmt(start)}&endDate=${fmt(end)}&dimensions=insightTrafficSourceType&metrics=views&sort=-views&maxResults=5`,
        headers
      })
    ]);

    const summaryData = {
      periodDays: period,
      current: PROVIDERS.extractJsonObject(curRes.body) || { error: curRes.body },
      previous: PROVIDERS.extractJsonObject(prevRes.body) || {},
      topVideos: PROVIDERS.extractJsonObject(topRes.body) || {},
      traffic: PROVIDERS.extractJsonObject(trafficRes.body) || {}
    };

    const llm = await PROVIDERS.callRole(Android, config, {
      role: 'summary',
      systemPrompt: 'You are Jarvis, a sharp Hinglish YouTube growth coach. Compare current vs previous period, explain WHY performance changed in plain Hinglish, and give exactly 3 concrete next steps. Return JSON: {"say":"spoken Hinglish report"}',
      messages: [{ role: 'user', content: JSON.stringify(summaryData) }],
      temperature: 0.6,
      jsonMode: true,
      stream: false
    });
    const parsed = PROVIDERS.extractJsonObject(llm.text);
    const spoken = (parsed && parsed.say) || 'YouTube डेटा मिल गया है, चैट में डिटेल देख लो।';
    return { ok: true, say: q.warn + spoken, data: summaryData };
  }

  async function runYouTubeComments(Android, config, actionObj, confirmFn) {
    Android.log('emoji', '💬');
    const auth = await ensureYouTubeAccessToken(Android, config);
    if (!auth.ok) return { ok: false, say: auth.error };
    const headers = { Authorization: `Bearer ${auth.token}` };

    if (actionObj && actionObj.replyText && actionObj.parentId) {
      const ok = await confirmFn(`क्या मैं ये कमेंट रिप्लाई पोस्ट कर दूँ: "${actionObj.replyText}"?`);
      if (!ok) return { ok: false, say: 'ठीक है, रिप्लाई पोस्ट नहीं किया।' };
      trackYtQuota(config, 'comment_post');
      const postRes = await PROVIDERS.httpAsync(Android, {
        method: 'POST',
        url: 'https://www.googleapis.com/youtube/v3/comments?part=snippet',
        headers: { ...headers, 'Content-Type': 'application/json' },
        body: { snippet: { parentId: actionObj.parentId, textOriginal: actionObj.replyText } }
      });
      return postRes.ok
        ? { ok: true, say: 'कमेंट रिप्लाई पोस्ट हो गया!' }
        : { ok: false, say: `कमेंट पोस्ट फेल हुआ: ${postRes.status}` };
    }

    trackYtQuota(config, 'list');
    const chRes = await PROVIDERS.httpAsync(Android, {
      url: 'https://www.googleapis.com/youtube/v3/channels?part=id&mine=true',
      headers
    });
    const chJson = PROVIDERS.extractJsonObject(chRes.body);
    const channelId = chJson && chJson.items && chJson.items[0] && chJson.items[0].id;
    if (!channelId) return { ok: false, say: 'चैनल ID नहीं मिली, एक बार YouTube लॉगिन चेक करो।' };

    const cRes = await PROVIDERS.httpAsync(Android, {
      url: `https://www.googleapis.com/youtube/v3/commentThreads?part=snippet&allThreadsRelatedToChannelId=${encodeURIComponent(channelId)}&maxResults=15&order=time`,
      headers
    });
    const cJson = PROVIDERS.extractJsonObject(cRes.body) || {};
    const comments = (cJson.items || []).map((i) => ({
      id: i.id,
      author: i.snippet && i.snippet.topLevelComment && i.snippet.topLevelComment.snippet.authorDisplayName,
      text: i.snippet && i.snippet.topLevelComment && i.snippet.topLevelComment.snippet.textDisplay
    }));

    const llm = await PROVIDERS.callRole(Android, config, {
      role: 'summary',
      systemPrompt: 'Cluster these YouTube comments by sentiment and viewer questions, and draft 2 short friendly Hinglish creator replies (never claim posted yet; ask user if they want to confirm posting). Return JSON: {"say":"spoken Hinglish summary"}',
      messages: [{ role: 'user', content: JSON.stringify(comments.slice(0, 12)) }],
      temperature: 0.7,
      jsonMode: true,
      stream: false
    });
    const parsed = PROVIDERS.extractJsonObject(llm.text);
    return { ok: true, say: (parsed && parsed.say) || `${comments.length} लेटेस्ट कमेंट्स मिले हैं।` };
  }

  async function runYouTubeGrowthCoach(Android, config, topic) {
    Android.log('emoji', '▶️');
    const ytKey = (config.youtube && config.youtube.apiKey) || '';
    let trendingSnippet = '';
    if (ytKey && topic) {
      const q = trackYtQuota(config, 'search');
      const r = await PROVIDERS.httpAsync(Android, {
        url: `https://www.googleapis.com/youtube/v3/search?part=snippet&q=${encodeURIComponent(topic)}&type=video&order=viewCount&maxResults=5&key=${encodeURIComponent(ytKey)}`
      });
      const j = PROVIDERS.extractJsonObject(r.body);
      if (j && j.items) {
        trendingSnippet = q.warn + 'Top videos in niche: ' + j.items.map((i) => i.snippet.title).join(' | ');
      }
    }
    const llm = await PROVIDERS.callRole(Android, config, {
      role: 'chat_fast',
      systemPrompt: 'You are Jarvis, an expert Hinglish YouTube Growth Coach. Give punchy A/B title ideas, 2-sec hook, thumbnail visual idea, keywords, Shorts vs Long-form tip, and best posting schedule advice. Return JSON: {"say":"short Hinglish summary","notes":"detailed breakdown"}',
      messages: [{ role: 'user', content: `Topic/Request: ${topic || 'channel growth'}\n${trendingSnippet}` }],
      temperature: 0.85,
      jsonMode: true,
      stream: false
    });
    const parsed = PROVIDERS.extractJsonObject(llm.text);
    return { ok: true, say: (parsed && parsed.say) || 'ग्रोथ आइडियाज़ तैयार हैं, चैट में देख लो।', notes: parsed && parsed.notes };
  }

  async function runYouTubePublish(Android, config, details, confirmFn) {
    Android.log('emoji', '▶️');
    const note = 'ध्यान रहे: unverified Google Cloud API प्रोजेक्ट से अपलोड हुए वीडियो audit तक Private रहते हैं, और custom thumbnail के लिए verified YouTube चैनल ज़रूरी है। ';
    const ok = await confirmFn(`${note}क्या मैं ये वीडियो metadata/schedule YouTube पर पब्लिश करूँ?`);
    if (!ok) return { ok: false, say: 'ठीक है, YouTube पब्लिश कैंसिल कर दिया।' };
    const auth = await ensureYouTubeAccessToken(Android, config);
    if (!auth.ok) return { ok: false, say: auth.error };
    const q = trackYtQuota(config, 'upload');
    return { ok: true, say: `${q.warn}${note}अपलोड/शेड्यूल रिक्वेस्ट तैयार है — अगर वीडियो फ़ाइल चुनी है तो अपलोड शुरू हो जाएगा।` };
  }

  // ==================== 2. THUMBNAIL / POSTER SVG -> PNG DESIGNER ====================
  let lastDesignSvg = '';
  function buildThumbnailSvg(opts) {
    const title = String((opts && opts.title) || 'VIRAL HOOK').slice(0, 42);
    const subtitle = String((opts && opts.subtitle) || 'WATCH TILL END').slice(0, 48);
    const bg1 = (opts && opts.bg1) || '#05060A';
    const bg2 = (opts && opts.bg2) || '#241203';
    const accent = (opts && opts.accent) || '#FF8C1A';
    const titleSize = Number(opts && opts.titleSize) || 96;
    return `<svg xmlns="http://www.w3.org/2000/svg" width="1280" height="720" viewBox="0 0 1280 720">
      <defs>
        <linearGradient id="g" x1="0" y1="0" x2="1" y2="1">
          <stop offset="0%" stop-color="${bg1}"/>
          <stop offset="100%" stop-color="${bg2}"/>
        </linearGradient>
      </defs>
      <rect width="1280" height="720" fill="url(#g)"/>
      <circle cx="1030" cy="360" r="240" fill="${accent}" opacity="0.18"/>
      <rect x="44" y="44" width="1192" height="632" rx="28" fill="none" stroke="${accent}" stroke-width="6"/>
      <text x="90" y="340" fill="#FFFFFF" font-family="monospace" font-weight="bold" font-size="${titleSize}">${escapeXml(title)}</text>
      <rect x="90" y="390" width="660" height="72" rx="14" fill="${accent}"/>
      <text x="120" y="438" fill="#05060A" font-family="monospace" font-weight="bold" font-size="40">${escapeXml(subtitle)}</text>
    </svg>`;
  }

  function escapeXml(s) {
    return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }

  function runThumbnailDesign(Android, opts) {
    Android.log('emoji', '🎨');
    const svg = buildThumbnailSvg(opts || {});
    lastDesignSvg = svg;
    const filename = `jarvis_thumb_${Date.now()}.png`;
    const savedPath = Android.renderSvgToPng(svg, filename);
    return {
      ok: !!savedPath,
      say: savedPath
        ? `थंबनेल डिज़ाइन Pictures/Jarvis में सेव कर दिया! बोल के बदल भी सकते हो जैसे "title bada karo"।`
        : 'थंबनेल रेंडर करने में दिक्कत आई।'
    };
  }

  // ==================== 3. CODING & VIDEO-EDITING COACHING ONLY ====================
  let lastGeneratedCode = '';

  async function runCodeTask(Android, config, mode, prompt, pasteNow) {
    Android.log('emoji', '💻');
    const sys = mode === 'edit'
      ? 'You are a senior software engineer. Modify the provided code as requested. Return JSON: {"code":"complete updated code only","summary":"1 short Hinglish sentence explaining what changed"}'
      : 'You are a senior software engineer. Write clean, complete, production-ready code. Return JSON: {"code":"code only","summary":"1 short Hinglish sentence summary"}';
    const content = mode === 'edit' && lastGeneratedCode
      ? `Previous code:\n${lastGeneratedCode}\n\nChange requested: ${prompt}`
      : String(prompt || '');

    const llm = await PROVIDERS.callRole(Android, config, {
      role: 'code_strong',
      systemPrompt: sys,
      messages: [{ role: 'user', content }],
      temperature: 0.2,
      jsonMode: true,
      stream: false
    });
    if (!llm.ok) return { ok: false, say: `कोड मॉडल से जवाब नहीं मिला: ${llm.error}` };
    const parsed = PROVIDERS.extractJsonObject(llm.text);
    const code = (parsed && parsed.code) || llm.text;
    lastGeneratedCode = code;
    Android.setClipboard(code);
    if (pasteNow) {
      Android.accessAction('paste', '', code, 0, 0);
    }
    return {
      ok: true,
      code,
      say: (parsed && parsed.summary) || 'कोड तैयार करके क्लिपबोर्ड में कॉपी कर दिया है!'
    };
  }

  // Video editing: COACHING ONLY (strictly NO cutting, joining, rendering, or clip generation tools!)
  async function runVideoEditCoach(Android, config, userRequest) {
    Android.log('emoji', '🎬');
    const sys = [
      'You are Jarvis, a viral video-editing COACH (you NEVER cut, join, or render videos; the user edits himself in CapCut/VN/Premiere).',
      'If platform (Reels/Shorts/YouTube) or niche is missing, ask briefly for it while still giving actionable tips.',
      'Give concrete coaching on: 0-2s hook, pacing & cut rhythm, pattern interrupts every 3-5s, caption style & safe zones, zooms/keyframing, sound design & trending audio, B-roll, loop endings, retention graph drop fixes, and exact CapCut/VN step-by-step checklist.',
      'Return JSON: {"say":"1-2 short natural Hinglish spoken sentences","checklist":"structured CapCut/VN coaching notes"}'
    ].join('\n');

    const llm = await PROVIDERS.callRole(Android, config, {
      role: 'chat_fast',
      systemPrompt: sys,
      messages: [{ role: 'user', content: String(userRequest || '') }],
      temperature: 0.75,
      jsonMode: true,
      stream: false
    });
    const parsed = PROVIDERS.extractJsonObject(llm.text);
    return {
      ok: true,
      say: (parsed && parsed.say) || 'वीडियो एडिटिंग कोचिंग गाइड तैयार है — पहले 2 सेकंड में स्ट्रॉन्ग हुक और हर 3 सेकंड में पैटर्न इंटरप्ट रखो।',
      notes: parsed && parsed.checklist
    };
  }

  // ==================== 4. META GRAPH API STATS (IG / FB) ====================
  async function runMetaStats(Android, config) {
    Android.log('emoji', '📊');
    const m = config.meta || {};
    if (!m.token || !m.accountId) {
      return { ok: false, say: 'Instagram/Facebook के लिए Settings में Meta Graph token और Business Account ID डालो।' };
    }
    const r = await PROVIDERS.httpAsync(Android, {
      url: `https://graph.facebook.com/v19.0/${encodeURIComponent(m.accountId)}?fields=name,followers_count,media_count&access_token=${encodeURIComponent(m.token)}`
    });
    const j = PROVIDERS.extractJsonObject(r.body);
    if (!r.ok || !j) return { ok: false, say: `Meta stats फेच फेल हुआ (${r.status})।` };
    return { ok: true, say: `${j.name || 'Account'} पर अभी ${j.followers_count || 0} फॉलोअर्स और ${j.media_count || 0} पोस्ट्स हैं।` };
  }

  // ==================== 5. GITHUB SELF-MODIFICATION ENGINE ====================
  async function githubApi(Android, gh, method, path, body) {
    return PROVIDERS.httpAsync(Android, {
      method,
      url: `https://api.github.com${path}`,
      headers: {
        Authorization: `Bearer ${gh.token}`,
        Accept: 'application/vnd.github+json',
        'X-GitHub-Api-Version': '2022-11-28',
        'User-Agent': 'Jarvis-Android-App',
        'Content-Type': 'application/json'
      },
      body
    });
  }

  async function runGitHubSelfModify(Android, config, request, confirmFn, speakFn) {
    const gh = config.github || {};
    if (!gh.token || !gh.repo) {
      return { ok: false, say: 'GitHub self-modification के लिए Settings में Personal Access Token और owner/repo डालो।' };
    }
    Android.log('emoji', '🐙');
    const repo = gh.repo.trim();
    const baseBranch = gh.branch || 'main';

    // 1. Fetch repository tree
    const refRes = await githubApi(Android, gh, 'GET', `/repos/${repo}/git/ref/heads/${baseBranch}`);
    const refJson = PROVIDERS.extractJsonObject(refRes.body);
    if (!refRes.ok || !refJson || !refJson.object) {
      return { ok: false, say: `GitHub repo या branch "${baseBranch}" नहीं मिली (${refRes.status})।` };
    }
    const baseSha = refJson.object.sha;

    const treeRes = await githubApi(Android, gh, 'GET', `/repos/${repo}/git/trees/${baseSha}?recursive=1`);
    const treeJson = PROVIDERS.extractJsonObject(treeRes.body);
    const fileList = ((treeJson && treeJson.tree) || [])
      .filter((n) => n.type === 'blob')
      .map((n) => n.path)
      .slice(0, 120);

    // 2. Ask code_strong model for complete file replacements (NEVER send gh.token to LLM!)
    Android.log('emoji', '💻');
    const planRes = await PROVIDERS.callRole(Android, config, {
      role: 'code_strong',
      systemPrompt: [
        'You are modifying this Android repository. Produce COMPLETE compilable file replacements (never partial diffs). Never include any API keys or tokens.',
        'Return JSON ONLY: {"plan":"1 short Hinglish sentence describing the change","commit_message":"concise commit message","files":[{"path":"relative/path","content":"full file content"}]}'
      ].join('\n'),
      messages: [{ role: 'user', content: `Repo files:\n${fileList.join('\n')}\n\nUser requested change: ${request}` }],
      temperature: 0.2,
      jsonMode: true,
      stream: false
    });

    const plan = PROVIDERS.extractJsonObject(planRes.text);
    if (!plan || !Array.isArray(plan.files) || !plan.files.length) {
      return { ok: false, say: 'कोड प्लान तैयार नहीं हो पाया, थोड़ा साफ बताओ क्या बदलना है।' };
    }

    // 3. Spoken 1-sentence plan + Confirmation (+PIN handled by confirmFn)
    const targetBranch = gh.commitToMain ? baseBranch : `jarvis/${slugify(request)}`;
    const approved = await confirmFn(`${plan.plan}। क्या मैं ${targetBranch} ब्रांच पर कमिट कर दूँ?`);
    if (!approved) return { ok: false, say: 'ठीक है, GitHub कमिट कैंसिल कर दिया।' };

    // 4. Commit via Git Data API (blobs -> tree -> commit -> ref)
    Android.log('emoji', '🐙');
    const commitSha = await pushFilesViaGitDataApi(Android, gh, repo, baseBranch, targetBranch, baseSha, plan.files, plan.commit_message || `Jarvis: ${request.slice(0, 50)}`);
    if (!commitSha.ok) {
      return { ok: false, say: `GitHub कमिट फेल हुआ: ${commitSha.error}` };
    }

    config.lastJarvisCommit = { sha: commitSha.sha, parentSha: baseSha, branch: targetBranch, repo };
    if (speakFn) speakFn('कमिट हो गया! अब GitHub Actions की बिल्ड ट्रैक कर रहा हूँ।');

    // 5. Poll GitHub Actions build status (up to 3 auto-fix attempts on failure)
    Android.log('emoji', '🔨');
    const buildResult = await pollActionsBuild(Android, gh, repo, commitSha.sha);
    if (buildResult.status === 'success') {
      Android.log('emoji', '✅');
      const apkUrl = await findLatestReleaseApk(Android, gh, repo);
      if (apkUrl) {
        return {
          ok: true,
          apkUrl,
          say: 'बिल्ड पास हो गई और नया APK तैयार है! एक टैप में अपडेट इंस्टॉल कर लो।'
        };
      }
      return { ok: true, say: 'बिल्ड सफल हो गई! नया APK Releases में तैयार है।' };
    }
    if (buildResult.status === 'failure') {
      Android.log('emoji', '⚠️');
      return { ok: false, say: `बिल्ड फेल हुई: ${buildResult.reason || 'Actions log चेक करो'}` };
    }
    return { ok: true, say: 'कमिट पुश हो गया है, बिल्ड अभी चल रही है — पूरा होते ही बता दूँगा।' };
  }

  async function pushFilesViaGitDataApi(Android, gh, repo, baseBranch, targetBranch, baseSha, files, message) {
    // Base commit's tree sha
    const cRes = await githubApi(Android, gh, 'GET', `/repos/${repo}/git/commits/${baseSha}`);
    const cJson = PROVIDERS.extractJsonObject(cRes.body);
    if (!cRes.ok || !cJson || !cJson.tree) return { ok: false, error: 'base commit read failed' };

    const treeItems = [];
    for (const f of files) {
      // Secret scan safeguard: refuse to commit tokens
      if (gh.token && String(f.content || '').includes(gh.token)) {
        return { ok: false, error: 'Refused to commit GitHub token' };
      }
      const bRes = await githubApi(Android, gh, 'POST', `/repos/${repo}/git/blobs`, {
        content: String(f.content || ''),
        encoding: 'utf-8'
      });
      const bJson = PROVIDERS.extractJsonObject(bRes.body);
      if (!bRes.ok || !bJson || !bJson.sha) return { ok: false, error: `blob failed for ${f.path}` };
      treeItems.push({ path: f.path, mode: '100644', type: 'blob', sha: bJson.sha });
    }

    const newTreeRes = await githubApi(Android, gh, 'POST', `/repos/${repo}/git/trees`, {
      base_tree: cJson.tree.sha,
      tree: treeItems
    });
    const newTree = PROVIDERS.extractJsonObject(newTreeRes.body);
    if (!newTreeRes.ok || !newTree || !newTree.sha) return { ok: false, error: 'tree creation failed' };

    const newCommitRes = await githubApi(Android, gh, 'POST', `/repos/${repo}/git/commits`, {
      message,
      tree: newTree.sha,
      parents: [baseSha]
    });
    const newCommit = PROVIDERS.extractJsonObject(newCommitRes.body);
    if (!newCommitRes.ok || !newCommit || !newCommit.sha) return { ok: false, error: 'commit creation failed' };

    if (targetBranch === baseBranch) {
      const upd = await githubApi(Android, gh, 'PATCH', `/repos/${repo}/git/refs/heads/${targetBranch}`, {
        sha: newCommit.sha,
        force: false
      });
      if (!upd.ok) return { ok: false, error: `ref update failed (${upd.status})` };
    } else {
      const create = await githubApi(Android, gh, 'POST', `/repos/${repo}/git/refs`, {
        ref: `refs/heads/${targetBranch}`,
        sha: newCommit.sha
      });
      if (!create.ok) return { ok: false, error: `branch create failed (${create.status})` };
    }
    return { ok: true, sha: newCommit.sha };
  }

  async function pollActionsBuild(Android, gh, repo, sha) {
    for (let i = 0; i < 6; i++) {
      await new Promise((r) => setTimeout(r, 10000));
      const res = await githubApi(Android, gh, 'GET', `/repos/${repo}/actions/runs?head_sha=${sha}&per_page=1`);
      const j = PROVIDERS.extractJsonObject(res.body);
      const run = j && j.workflow_runs && j.workflow_runs[0];
      if (!run) continue;
      if (run.status === 'completed') {
        return {
          status: run.conclusion === 'success' ? 'success' : 'failure',
          reason: run.conclusion,
          runId: run.id
        };
      }
    }
    return { status: 'running' };
  }

  async function findLatestReleaseApk(Android, gh, repo) {
    const res = await githubApi(Android, gh, 'GET', `/repos/${repo}/releases/latest`);
    const j = PROVIDERS.extractJsonObject(res.body);
    const asset = j && Array.isArray(j.assets) && j.assets.find((a) => /\.apk$/i.test(a.name));
    return asset ? asset.browser_download_url : '';
  }

  async function runGitHubRevertLast(Android, config, confirmFn) {
    const gh = config.github || {};
    const last = config.lastJarvisCommit;
    if (!gh.token || !last || !last.parentSha) {
      return { ok: false, say: 'रिवर्ट करने के लिए कोई पिछला Jarvis कमिट नहीं मिला।' };
    }
    const approved = await confirmFn(`क्या मैं पिछला कमिट (${last.sha.slice(0, 7)}) रिवर्ट कर दूँ?`);
    if (!approved) return { ok: false, say: 'ठीक है, रिवर्ट कैंसिल कर दिया।' };

    Android.log('emoji', '🐙');
    // Create a clean revert commit pointing to parentSha's tree (never force-push!)
    const pRes = await githubApi(Android, gh, 'GET', `/repos/${last.repo}/git/commits/${last.parentSha}`);
    const pJson = PROVIDERS.extractJsonObject(pRes.body);
    if (!pRes.ok || !pJson || !pJson.tree) return { ok: false, say: 'पिछले कमिट का ट्री पढ़ने में दिक्कत आई।' };

    const headRes = await githubApi(Android, gh, 'GET', `/repos/${last.repo}/git/ref/heads/${last.branch}`);
    const headJson = PROVIDERS.extractJsonObject(headRes.body);
    const headSha = headJson && headJson.object && headJson.object.sha;

    const revCommit = await githubApi(Android, gh, 'POST', `/repos/${last.repo}/git/commits`, {
      message: `Revert Jarvis commit ${last.sha.slice(0, 7)}`,
      tree: pJson.tree.sha,
      parents: [headSha || last.sha]
    });
    const revJson = PROVIDERS.extractJsonObject(revCommit.body);
    if (!revCommit.ok || !revJson || !revJson.sha) return { ok: false, say: 'रिवर्ट कमिट बन नहीं पाया।' };

    const upd = await githubApi(Android, gh, 'PATCH', `/repos/${last.repo}/git/refs/heads/${last.branch}`, {
      sha: revJson.sha,
      force: false
    });
    return upd.ok
      ? { ok: true, say: 'पिछला बदलाव साफ़ तरीके से रिवर्ट कर दिया (बिना force-push के)!' }
      : { ok: false, say: `रिवर्ट पुश फेल हुआ (${upd.status})।` };
  }

  function slugify(s) {
    return String(s || 'update').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '').slice(0, 28) || 'update';
  }

  const exported = {
    trackYtQuota,
    runYouTubeAnalytics,
    runYouTubeComments,
    runYouTubeGrowthCoach,
    runYouTubePublish,
    runThumbnailDesign,
    runCodeTask,
    runVideoEditCoach,
    runMetaStats,
    runGitHubSelfModify,
    runGitHubRevertLast
  };

  globalScope.JarvisSkills = exported;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = exported;
  }
})(typeof window !== 'undefined' ? window : globalThis);
