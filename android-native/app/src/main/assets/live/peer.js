// Made from filelink-website/src/lib/livePeer.ts by scripts/build-live.mjs
"use strict";
var FileLinkLive = (() => {
  var __defProp = Object.defineProperty;
  var __getOwnPropDesc = Object.getOwnPropertyDescriptor;
  var __getOwnPropNames = Object.getOwnPropertyNames;
  var __hasOwnProp = Object.prototype.hasOwnProperty;
  var __export = (target, all) => {
    for (var name in all)
      __defProp(target, name, { get: all[name], enumerable: true });
  };
  var __copyProps = (to, from, except, desc) => {
    if (from && typeof from === "object" || typeof from === "function") {
      for (let key of __getOwnPropNames(from))
        if (!__hasOwnProp.call(to, key) && key !== except)
          __defProp(to, key, { get: () => from[key], enumerable: !(desc = __getOwnPropDesc(from, key)) || desc.enumerable });
    }
    return to;
  };
  var __toCommonJS = (mod) => __copyProps(__defProp({}, "__esModule", { value: true }), mod);

  // src/lib/livePeer.ts
  var livePeer_exports = {};
  __export(livePeer_exports, {
    LivePeer: () => LivePeer,
    STUN: () => STUN,
    gathered: () => gathered,
    withAddresses: () => withAddresses
  });
  var STUN = [
    { urls: ["stun:stun.l.google.com:19302", "stun:stun.cloudflare.com:3478"] }
  ];
  function withAddresses(sdp, ips = []) {
    if (!ips.length) return sdp;
    return sdp.split("\r\n").flatMap(
      (line) => /^a=candidate:.* [\w-]+\.local /.test(line) ? ips.map(
        (ip, i) => line.replace(/ [\w-]+\.local /, ` ${ip} `).replace(/^a=candidate:(\S+)/, (_, f) => `a=candidate:${f}${i}`)
      ) : [line]
    ).join("\r\n");
  }
  function gathered(pc, most = 1200) {
    return new Promise((done) => {
      if (pc.iceGatheringState === "complete") return done();
      const t = setTimeout(done, most);
      pc.addEventListener("icegatheringstatechange", () => {
        if (pc.iceGatheringState !== "complete") return;
        clearTimeout(t);
        done();
      });
    });
  }
  var LivePeer = class {
    constructor(o) {
      this.o = o;
    }
    o;
    pc = null;
    keys = null;
    moves = null;
    waiting = /* @__PURE__ */ new Map();
    next = 0;
    last = 0;
    settle = 0;
    /** Mouse and keyboard can be sent. */
    open = false;
    /** Resolves when the picture and the mouse are there; throws when no direct way exists. */
    async start(most = 9e3) {
      var _a, _b;
      const pc = this.pc = new RTCPeerConnection({
        iceServers: this.o.ice ?? STUN,
        bundlePolicy: "max-bundle"
      });
      const { receiver } = pc.addTransceiver("video", { direction: "recvonly" });
      Object.assign(receiver, { playoutDelayHint: 0, jitterBufferTarget: 0 });
      const keys = this.keys = pc.createDataChannel("keys");
      this.moves = pc.createDataChannel("moves", { ordered: false, maxRetransmits: 0 });
      this.moves.onmessage = keys.onmessage = (e) => this.heard(String(e.data));
      pc.ontrack = (e) => {
        this.o.video.srcObject = e.streams[0] ?? new MediaStream([e.track]);
        void this.o.video.play().catch(() => void 0);
      };
      let answered = () => void 0;
      const ready = new Promise((yes, no) => {
        let t = 0;
        answered = () => void (t = setTimeout(() => no(new Error("No direct connection")), most));
        keys.onopen = () => {
          clearTimeout(t);
          this.open = true;
          yes();
        };
        let lost = 0;
        pc.onconnectionstatechange = () => {
          clearTimeout(lost);
          const s = pc.connectionState;
          if (s === "failed" || s === "closed") {
            clearTimeout(t);
            no(new Error("No direct connection"));
            this.end();
          } else if (s === "disconnected") lost = setTimeout(() => this.end(), 4e3);
        };
        keys.onclose = () => this.end();
      });
      ready.catch(() => void 0);
      try {
        await pc.setLocalDescription(await pc.createOffer());
        await gathered(pc);
        const a = await this.o.signal(withAddresses(pc.localDescription.sdp, this.o.ips));
        if (!(a == null ? void 0 : a.answer)) throw new Error("No direct connection");
        if (a.width && a.height) (_b = (_a = this.o).onSize) == null ? void 0 : _b.call(_a, a.width, a.height);
        answered();
        await pc.setRemoteDescription({ type: "answer", sdp: a.answer });
        await ready;
      } catch (e) {
        this.close();
        throw e;
      }
    }
    heard(text) {
      var _a, _b, _c, _d;
      const m = JSON.parse(text);
      if (m["t"] === "p") return (_b = (_a = this.o).onPointer) == null ? void 0 : _b.call(_a, m["x"], m["y"]);
      if (m["t"] === "s") return (_d = (_c = this.o).onSize) == null ? void 0 : _d.call(_c, m["w"], m["h"]);
      const w = this.waiting.get(m["id"]);
      if (!w) return;
      this.waiting.delete(m["id"]);
      if (m["error"]) w.no(Object.assign(new Error(m["error"]), { code: m["code"] }));
      else w.yes(m["result"]);
    }
    /** The pointer goes here. Nothing waits for it. */
    move(x, y) {
      if (!this.open || !this.moves) return;
      if (this.moves.readyState === "open" && this.moves.bufferedAmount < 4096)
        this.moves.send(JSON.stringify({ n: ++this.last, x, y }));
      clearTimeout(this.settle);
      this.settle = setTimeout(
        () => void this.call("cursorMove", { x, y }).catch(() => void 0),
        60
      );
    }
    /** A click, a key, the wheel … in the order they were made. */
    call(command, params = {}) {
      var _a;
      if (!this.open || ((_a = this.keys) == null ? void 0 : _a.readyState) !== "open")
        return Promise.reject(new Error("The connection to the PC was lost"));
      clearTimeout(this.settle);
      const id = ++this.next;
      return new Promise((yes, no) => {
        this.waiting.set(id, { yes, no });
        this.keys.send(JSON.stringify({ ...params, id, n: this.last, command }));
      });
    }
    /** Is everything inside one network? */
    async sameNetwork() {
      var _a;
      const all = await ((_a = this.pc) == null ? void 0 : _a.getStats());
      let same = false;
      all == null ? void 0 : all.forEach((s) => {
        var _a2, _b;
        if (s.type !== "candidate-pair" || !s.nominated || s.state !== "succeeded") return;
        const a = (_a2 = all.get(s.localCandidateId)) == null ? void 0 : _a2.candidateType;
        const b = (_b = all.get(s.remoteCandidateId)) == null ? void 0 : _b.candidateType;
        same = (a === "host" || a === "prflx") && (b === "host" || b === "prflx");
      });
      return same;
    }
    end() {
      var _a, _b;
      if (!this.pc) return;
      const told = this.open;
      this.close();
      if (told) (_b = (_a = this.o).onEnd) == null ? void 0 : _b.call(_a);
    }
    close() {
      clearTimeout(this.settle);
      this.open = false;
      const pc = this.pc;
      this.pc = null;
      for (const w of this.waiting.values()) w.no(new Error("The connection to the PC was lost"));
      this.waiting.clear();
      pc == null ? void 0 : pc.close();
    }
  };
  return __toCommonJS(livePeer_exports);
})();
