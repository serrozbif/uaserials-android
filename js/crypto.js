/* SHA-512, PBKDF2 and AES-256-CBC decryption in ES5: the TV may lack WebCrypto. */
(function (root) {
  'use strict';

  var K = ('428a2f98d728ae22 7137449123ef65cd b5c0fbcfec4d3b2f e9b5dba58189dbbc 3956c25bf348b538 ' +
    '59f111f1b605d019 923f82a4af194f9b ab1c5ed5da6d8118 d807aa98a3030242 12835b0145706fbe ' +
    '243185be4ee4b28c 550c7dc3d5ffb4e2 72be5d74f27b896f 80deb1fe3b1696b1 9bdc06a725c71235 ' +
    'c19bf174cf692694 e49b69c19ef14ad2 efbe4786384f25e3 0fc19dc68b8cd5b5 240ca1cc77ac9c65 ' +
    '2de92c6f592b0275 4a7484aa6ea6e483 5cb0a9dcbd41fbd4 76f988da831153b5 983e5152ee66dfab ' +
    'a831c66d2db43210 b00327c898fb213f bf597fc7beef0ee4 c6e00bf33da88fc2 d5a79147930aa725 ' +
    '06ca6351e003826f 142929670a0e6e70 27b70a8546d22ffc 2e1b21385c26c926 4d2c6dfc5ac42aed ' +
    '53380d139d95b3df 650a73548baf63de 766a0abb3c77b2a8 81c2c92e47edaee6 92722c851482353b ' +
    'a2bfe8a14cf10364 a81a664bbc423001 c24b8b70d0f89791 c76c51a30654be30 d192e819d6ef5218 ' +
    'd69906245565a910 f40e35855771202a 106aa07032bbd1b8 19a4c116b8d2d0c8 1e376c085141ab53 ' +
    '2748774cdf8eeb99 34b0bcb5e19b48a8 391c0cb3c5c95a63 4ed8aa4ae3418acb 5b9cca4f7763e373 ' +
    '682e6ff3d6b2b8a3 748f82ee5defb2fc 78a5636f43172f60 84c87814a1f0ab72 8cc702081a6439ec ' +
    '90befffa23631e28 a4506cebde82bde9 bef9a3f7b2c67915 c67178f2e372532b ca273eceea26619c ' +
    'd186b8c721c0c207 eada7dd6cde0eb1e f57d4f7fee6ed178 06f067aa72176fba 0a637dc5a2c898a6 ' +
    '113f9804bef90dae 1b710b35131c471b 28db77f523047d84 32caab7b40c72493 3c9ebe0a15c9bebc ' +
    '431d67c49c100d4c 4cc5d4becb3e42b6 597f299cfc657e2a 5fcb6fab3ad6faec 6c44198c4a475817').split(' ');
  var KH = K.map(function (w) { return parseInt(w.slice(0, 8), 16) | 0; });
  var KL = K.map(function (w) { return parseInt(w.slice(8), 16) | 0; });
  var IV = [0x6a09e667, 0xf3bcc908, 0xbb67ae85, 0x84caa73b, 0x3c6ef372, 0xfe94f82b, 0xa54ff53a, 0x5f1d36f1,
    0x510e527f, 0xade682d1, 0x9b05688c, 0x2b3e6c1f, 0x1f83d9ab, 0xfb41bd6b, 0x5be0cd19, 0x137e2179];
  var WH = new Array(80);
  var WL = new Array(80);

  // state: 16 int32 (hi, lo pairs); block: 32 int32 words.
  function compress(state, block) {
    var i, h, l, x, y, s0h, s0l, s1h, s1l;
    for (i = 0; i < 16; i++) { WH[i] = block[2 * i]; WL[i] = block[2 * i + 1]; }
    for (i = 16; i < 80; i++) {
      x = WH[i - 15]; y = WL[i - 15];
      s0h = ((x >>> 1) | (y << 31)) ^ ((x >>> 8) | (y << 24)) ^ (x >>> 7);
      s0l = ((y >>> 1) | (x << 31)) ^ ((y >>> 8) | (x << 24)) ^ ((y >>> 7) | (x << 25));
      x = WH[i - 2]; y = WL[i - 2];
      s1h = ((x >>> 19) | (y << 13)) ^ ((y >>> 29) | (x << 3)) ^ (x >>> 6);
      s1l = ((y >>> 19) | (x << 13)) ^ ((x >>> 29) | (y << 3)) ^ ((y >>> 6) | (x << 26));
      l = (WL[i - 16] >>> 0) + (s0l >>> 0) + (WL[i - 7] >>> 0) + (s1l >>> 0);
      h = WH[i - 16] + s0h + WH[i - 7] + s1h + Math.floor(l / 4294967296);
      WH[i] = h | 0; WL[i] = l | 0;
    }
    var ah = state[0], al = state[1], bh = state[2], bl = state[3], ch = state[4], cl = state[5];
    var dh = state[6], dl = state[7], eh = state[8], el = state[9], fh = state[10], fl = state[11];
    var gh = state[12], gl = state[13], hh = state[14], hl = state[15];
    for (i = 0; i < 80; i++) {
      s1h = ((eh >>> 14) | (el << 18)) ^ ((eh >>> 18) | (el << 14)) ^ ((el >>> 9) | (eh << 23));
      s1l = ((el >>> 14) | (eh << 18)) ^ ((el >>> 18) | (eh << 14)) ^ ((eh >>> 9) | (el << 23));
      l = (hl >>> 0) + (s1l >>> 0) + (((el & fl) ^ (~el & gl)) >>> 0) + (KL[i] >>> 0) + (WL[i] >>> 0);
      var t1h = (hh + s1h + ((eh & fh) ^ (~eh & gh)) + KH[i] + WH[i] + Math.floor(l / 4294967296)) | 0;
      var t1l = l | 0;
      s0h = ((ah >>> 28) | (al << 4)) ^ ((al >>> 2) | (ah << 30)) ^ ((al >>> 7) | (ah << 25));
      s0l = ((al >>> 28) | (ah << 4)) ^ ((ah >>> 2) | (al << 30)) ^ ((ah >>> 7) | (al << 25));
      l = (s0l >>> 0) + (((al & bl) ^ (al & cl) ^ (bl & cl)) >>> 0);
      var t2h = (s0h + ((ah & bh) ^ (ah & ch) ^ (bh & ch)) + Math.floor(l / 4294967296)) | 0;
      var t2l = l | 0;
      hh = gh; hl = gl; gh = fh; gl = fl; fh = eh; fl = el;
      l = (dl >>> 0) + (t1l >>> 0);
      eh = (dh + t1h + Math.floor(l / 4294967296)) | 0; el = l | 0;
      dh = ch; dl = cl; ch = bh; cl = bl; bh = ah; bl = al;
      l = (t1l >>> 0) + (t2l >>> 0);
      ah = (t1h + t2h + Math.floor(l / 4294967296)) | 0; al = l | 0;
    }
    var v = [ah, al, bh, bl, ch, cl, dh, dl, eh, el, fh, fl, gh, gl, hh, hl];
    var out = new Array(16);
    for (i = 0; i < 16; i += 2) {
      l = (state[i + 1] >>> 0) + (v[i + 1] >>> 0);
      out[i] = (state[i] + v[i] + Math.floor(l / 4294967296)) | 0;
      out[i + 1] = l | 0;
    }
    return out;
  }

  /* Hashes bytes that follow `before` already-compressed bytes into the given state. */
  function finish(state, bytes, before) {
    var data = bytes.slice();
    var bits = (before + bytes.length) * 8;
    data.push(128);
    while (data.length % 128 !== 112) data.push(0);
    for (var i = 15; i >= 0; i--) data.push(i > 5 ? 0 : Math.floor(bits / Math.pow(2, 8 * i)) & 255);
    for (var o = 0; o < data.length; o += 128) state = compress(state, words(data, o));
    return state;
  }

  function words(bytes, offset) {
    var w = new Array(32);
    for (var i = 0; i < 32; i++) {
      var p = offset + 4 * i;
      w[i] = (bytes[p] << 24) | (bytes[p + 1] << 16) | (bytes[p + 2] << 8) | bytes[p + 3];
    }
    return w;
  }

  function toBytes(state) {
    var out = [];
    for (var i = 0; i < state.length; i++) out.push(state[i] >>> 24, (state[i] >>> 16) & 255, (state[i] >>> 8) & 255, state[i] & 255);
    return out;
  }

  /* PBKDF2-HMAC-SHA512, first output block only (at most 64 bytes). */
  function pbkdf2(password, salt, iterations, length) {
    var key = password.length > 128 ? toBytes(finish(IV, password, 0)) : password.slice();
    while (key.length < 128) key.push(0);
    var inner = compress(IV, words(key.map(function (b) { return b ^ 0x36; }), 0));
    var outer = compress(IV, words(key.map(function (b) { return b ^ 0x5c; }), 0));
    var u = finish(outer, toBytes(finish(inner, salt.concat([0, 0, 0, 1]), 128)), 128);
    var result = u.slice();
    // Later rounds hash exactly 64 bytes, so the padded block is fixed apart from its first 16 words.
    var block = [];
    for (var i = 16; i < 32; i++) block[i] = 0;
    block[16] = 0x80000000 | 0;
    block[31] = 1536;
    for (var n = 1; n < iterations; n++) {
      for (i = 0; i < 16; i++) block[i] = u[i];
      var mid = compress(inner, block);
      for (i = 0; i < 16; i++) block[i] = mid[i];
      u = compress(outer, block);
      for (i = 0; i < 16; i++) result[i] ^= u[i];
    }
    return toBytes(result).slice(0, length);
  }

  var SBOX = [];
  var INV = [];
  var MUL = {};
  function times(a, b) {
    var r = 0;
    while (b) {
      if (b & 1) r ^= a;
      a = ((a << 1) ^ (a & 128 ? 0x1b : 0)) & 255;
      b >>= 1;
    }
    return r;
  }
  (function tables() {
    var p = 1, q = 1;
    do {
      p = (p ^ (p << 1) ^ (p & 128 ? 0x1b : 0)) & 255;
      q ^= q << 1; q ^= q << 2; q ^= q << 4; q &= 255;
      if (q & 128) q ^= 9;
      SBOX[p] = (q ^ rot(q, 1) ^ rot(q, 2) ^ rot(q, 3) ^ rot(q, 4) ^ 0x63) & 255;
    } while (p !== 1);
    SBOX[0] = 0x63;
    for (var i = 0; i < 256; i++) INV[SBOX[i]] = i;
    [9, 11, 13, 14].forEach(function (m) {
      MUL[m] = [];
      for (var j = 0; j < 256; j++) MUL[m][j] = times(j, m);
    });
    function rot(x, s) { return ((x << s) | (x >>> (8 - s))) & 255; }
  })();

  function expand(key) {
    var w = key.slice();
    var rcon = 1;
    for (var i = 32; i < 240; i += 4) {
      var t = w.slice(i - 4, i);
      if (i % 32 === 0) {
        t = [SBOX[t[1]] ^ rcon, SBOX[t[2]], SBOX[t[3]], SBOX[t[0]]];
        rcon = times(rcon, 2);
      } else if (i % 32 === 16) {
        t = [SBOX[t[0]], SBOX[t[1]], SBOX[t[2]], SBOX[t[3]]];
      }
      for (var j = 0; j < 4; j++) w[i + j] = w[i + j - 32] ^ t[j];
    }
    return w;
  }

  function decryptBlock(input, w) {
    var s = new Array(16), t = new Array(16), r, i;
    for (i = 0; i < 16; i++) s[i] = input[i] ^ w[224 + i];
    for (r = 13; r >= 0; r--) {
      // Inverse ShiftRows and SubBytes, then the round key.
      for (i = 0; i < 16; i++) t[i] = INV[s[(i + 16 - 4 * (i % 4)) % 16]] ^ w[16 * r + i];
      if (r === 0) return t;
      for (i = 0; i < 16; i += 4) {
        var a = t[i], b = t[i + 1], c = t[i + 2], d = t[i + 3];
        s[i] = MUL[14][a] ^ MUL[11][b] ^ MUL[13][c] ^ MUL[9][d];
        s[i + 1] = MUL[9][a] ^ MUL[14][b] ^ MUL[11][c] ^ MUL[13][d];
        s[i + 2] = MUL[13][a] ^ MUL[9][b] ^ MUL[14][c] ^ MUL[11][d];
        s[i + 3] = MUL[11][a] ^ MUL[13][b] ^ MUL[9][c] ^ MUL[14][d];
      }
    }
  }

  function decryptCbc(data, key, iv) {
    var w = expand(key), out = [], prev = iv;
    if (!data.length || data.length % 16) throw new Error('Bad ciphertext');
    for (var o = 0; o < data.length; o += 16) {
      var block = data.slice(o, o + 16);
      var plain = decryptBlock(block, w);
      for (var i = 0; i < 16; i++) out.push(plain[i] ^ prev[i]);
      prev = block;
    }
    var pad = out[out.length - 1];
    if (pad < 1 || pad > 16) throw new Error('Bad padding');
    return out.slice(0, out.length - pad);
  }

  var api = { pbkdf2: pbkdf2, decryptCbc: decryptCbc };
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.UaCrypto = api;
})(this);
