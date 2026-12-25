(() => {
  if (window.__ZEX_DUAL_STUDIO_DSP__) return;
  window.__ZEX_DUAL_STUDIO_DSP__ = true;

  const cfg = {
    micOn: true,
    duckOthers: false,
    gainDb: 14,
    boomDb: 7,
    presenceDb: 8,
    echoMix: 0.22,
    whisperOn: true,
    clipInject: true,
    clipOnly: false
  };

  let ctx = null, nodes = null;
  const dbToLin = (d) => Math.pow(10, d / 20);
  const clamp = (v, lo, hi) => (v < lo ? lo : v > hi ? hi : v);

  function ensureGraph() {
    if (ctx && nodes) {
      if (ctx.state === "suspended") ctx.resume().catch(() => {});
      return nodes;
    }
    const AC = window.AudioContext || window.webkitAudioContext;
    if (!AC) return null;
    ctx = new AC({ latencyHint: "interactive" });

    const micMute = ctx.createGain();
    const sfxBus = ctx.createGain();
    const clipToInj = ctx.createGain();
    const clipToDir = ctx.createGain();
    const injectBus = ctx.createGain();

    const hpf = ctx.createBiquadFilter(); hpf.type = "highpass"; hpf.frequency.value = 100;
    const lpf = ctx.createBiquadFilter(); lpf.type = "lowpass"; lpf.frequency.value = 5900;
    const pre = ctx.createGain();
    const boom = ctx.createBiquadFilter(); boom.type = "peaking"; boom.frequency.value = 125; boom.Q.value = 0.85;
    const pres = ctx.createBiquadFilter(); pres.type = "peaking"; pres.frequency.value = 2200; pres.Q.value = 1.05;
    const comp = ctx.createDynamicsCompressor(); comp.threshold.value = -24; comp.ratio.value = 6.0; comp.attack.value = 0.004; comp.release.value = 0.09;
    const dry = ctx.createGain();
    const del = ctx.createDelay(1.2); del.delayTime.value = 0.32;
    const delLp = ctx.createBiquadFilter(); delLp.type = "lowpass"; delLp.frequency.value = 2000;
    const fb = ctx.createGain(); fb.gain.value = 0.46;
    const wet = ctx.createGain();
    const sum = ctx.createGain();
    const lim = ctx.createDynamicsCompressor(); lim.threshold.value = -0.3; lim.knee.value = 0; lim.ratio.value = 20; lim.attack.value = 0.001; lim.release.value = 0.04;
    const dest = ctx.createMediaStreamDestination();

    micMute.connect(injectBus);
    sfxBus.connect(clipToInj); clipToInj.connect(injectBus);
    sfxBus.connect(clipToDir); clipToDir.connect(sum);

    injectBus.connect(hpf); hpf.connect(lpf); lpf.connect(pre);
    pre.connect(boom); boom.connect(pres); pres.connect(comp);
    comp.connect(dry); dry.connect(sum);
    comp.connect(del); del.connect(delLp); delLp.connect(fb); fb.connect(del); delLp.connect(wet); wet.connect(sum);
    sum.connect(lim); lim.connect(dest);

    nodes = { micMute, sfxBus, clipToInj, clipToDir, pre, boom, pres, dry, wet, dest };
    applyCfg();
    return nodes;
  }

  function applyCfg() {
    document.querySelectorAll("audio,video").forEach((el) => {
      try { el.volume = cfg.duckOthers ? 0.08 : 1.0; } catch (_) {}
    });
    if (!ctx || !nodes) return;
    const now = ctx.currentTime;
    nodes.micMute.gain.setTargetAtTime(cfg.micOn && !cfg.clipOnly ? 1.0 : 0.0, now, 0.01);
    nodes.clipToInj.gain.setTargetAtTime(cfg.clipInject ? 1.0 : 0.0, now, 0.01);
    nodes.clipToDir.gain.setTargetAtTime(cfg.clipInject ? 0.0 : 1.0, now, 0.01);
    const whBonus = cfg.whisperOn ? 3.5 : 0.0;
    nodes.pre.gain.setTargetAtTime(dbToLin(clamp(cfg.gainDb + whBonus, -6, 22)), now, 0.015);
    nodes.boom.gain.setTargetAtTime(clamp(cfg.boomDb, 0, 14), now, 0.02);
    nodes.pres.gain.setTargetAtTime(clamp(cfg.presenceDb, 0, 14), now, 0.02);
    const mx = clamp(cfg.echoMix, 0, 0.80);
    nodes.dry.gain.setTargetAtTime(1.0 - mx * 0.2, now, 0.015);
    nodes.wet.gain.setTargetAtTime(mx, now, 0.02);
  }

  window.__ZEX_UPDATE_CFG__ = (next) => {
    Object.assign(cfg, next || {});
    applyCfg();
  };

  window.__ZEX_FIRE_BOOM__ = () => {
    const n = ensureGraph(); if (!n) return;
    const now = ctx.currentTime;
    const osc = ctx.createOscillator(), g = ctx.createGain();
    osc.type = "triangle";
    osc.frequency.setValueAtTime(175, now);
    osc.frequency.exponentialRampToValueAtTime(48, now + 0.35);
    g.gain.setValueAtTime(0.001, now);
    g.gain.linearRampToValueAtTime(0.85, now + 0.008);
    g.gain.exponentialRampToValueAtTime(0.001, now + 0.42);
    osc.connect(g); g.connect(n.sfxBus);
    osc.start(now); osc.stop(now + 0.45);
  };

  window.__ZEX_PLAY_BASE64__ = (b64) => {
    const n = ensureGraph(); if (!n) return;
    try {
      const bin = atob(b64);
      const u8 = new Uint8Array(bin.length);
      for (let i = 0; i < bin.length; i++) u8[i] = bin.charCodeAt(i);
      ctx.decodeAudioData(u8.buffer, (buf) => {
        const src = ctx.createBufferSource();
        src.buffer = buf;
        src.connect(n.sfxBus);
        src.start(0);
      });
    } catch (_) {}
  };

  if (navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
    const orig = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);
    navigator.mediaDevices.getUserMedia = async (constraints) => {
      if (constraints && constraints.audio && cfg.clipOnly) {
        const n = ensureGraph();
        if (n) return n.dest.stream;
      }
      const raw = await orig(constraints);
      if (!constraints || !constraints.audio) return raw;
      try {
        const n = ensureGraph();
        if (!n) return raw;
        const src = ctx.createMediaStreamSource(new MediaStream(raw.getAudioTracks()));
        src.connect(n.micMute);
        return new MediaStream([...n.dest.stream.getAudioTracks(), ...raw.getVideoTracks()]);
      } catch (_) { return raw; }
    };
  }
})();
