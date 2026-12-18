package dev.synthetiq.bookkit.runtime

/**
 * Lightweight Web API polyfills (`URL`, `URLSearchParams`, `TextEncoder`, `TextDecoder`,
 * `atob`, `btoa`, `console`, `fetchv2`, `pagev2`, `reportProgress`) injected into QuickJS.
 */
internal object JsPolyfills {
    val SCRIPT = """
        (function() {
          if (typeof globalThis.console === "undefined") {
            globalThis.console = {
              log: function() {},
              info: function() {},
              warn: function() {},
              error: function() {},
              debug: function() {}
            };
          }

          if (typeof globalThis.URLSearchParams === "undefined") {
            function URLSearchParams(init) {
              this._entries = [];
              if (!init) return;
              if (typeof init === "string") {
                var s = init.charAt(0) === "?" ? init.slice(1) : init;
                if (!s) return;
                var parts = s.split("&");
                for (var i = 0; i < parts.length; i++) {
                  var p = parts[i];
                  if (!p) continue;
                  var eq = p.indexOf("=");
                  var k = eq >= 0 ? p.slice(0, eq) : p;
                  var v = eq >= 0 ? p.slice(eq + 1) : "";
                  this._entries.push([
                    decodeURIComponent(k.replace(/\+/g, " ")),
                    decodeURIComponent(v.replace(/\+/g, " "))
                  ]);
                }
              } else if (Array.isArray(init)) {
                for (var j = 0; j < init.length; j++) {
                  this._entries.push([String(init[j][0]), String(init[j][1])]);
                }
              } else if (typeof init === "object") {
                var keys = Object.keys(init);
                for (var m = 0; m < keys.length; m++) {
                  this._entries.push([keys[m], String(init[keys[m]])]);
                }
              }
            }
            URLSearchParams.prototype.append = function(k, v) {
              this._entries.push([String(k), String(v)]);
            };
            URLSearchParams.prototype.set = function(k, v) {
              var key = String(k), val = String(v), replaced = false, out = [];
              for (var i = 0; i < this._entries.length; i++) {
                if (this._entries[i][0] === key) {
                  if (!replaced) { out.push([key, val]); replaced = true; }
                } else {
                  out.push(this._entries[i]);
                }
              }
              if (!replaced) out.push([key, val]);
              this._entries = out;
            };
            URLSearchParams.prototype.get = function(k) {
              var key = String(k);
              for (var i = 0; i < this._entries.length; i++) {
                if (this._entries[i][0] === key) return this._entries[i][1];
              }
              return null;
            };
            URLSearchParams.prototype.getAll = function(k) {
              var key = String(k), out = [];
              for (var i = 0; i < this._entries.length; i++) {
                if (this._entries[i][0] === key) out.push(this._entries[i][1]);
              }
              return out;
            };
            URLSearchParams.prototype.has = function(k) {
              return this.get(k) !== null;
            };
            URLSearchParams.prototype.delete = function(k) {
              var key = String(k);
              this._entries = this._entries.filter(function(e) { return e[0] !== key; });
            };
            URLSearchParams.prototype.entries = function() {
              return this._entries.slice()[Symbol.iterator]();
            };
            URLSearchParams.prototype.keys = function() {
              return this._entries.map(function(e) { return e[0]; })[Symbol.iterator]();
            };
            URLSearchParams.prototype.values = function() {
              return this._entries.map(function(e) { return e[1]; })[Symbol.iterator]();
            };
            URLSearchParams.prototype.forEach = function(cb, thisArg) {
              for (var i = 0; i < this._entries.length; i++) {
                cb.call(thisArg, this._entries[i][1], this._entries[i][0], this);
              }
            };
            URLSearchParams.prototype[Symbol.iterator] = URLSearchParams.prototype.entries;
            URLSearchParams.prototype.toString = function() {
              return this._entries.map(function(e) {
                return encodeURIComponent(e[0]) + "=" + encodeURIComponent(e[1]);
              }).join("&");
            };
            globalThis.URLSearchParams = URLSearchParams;
          }

          if (typeof globalThis.URL === "undefined") {
            function parseRawUrl(input, base) {
              var str = String(input);
              var absMatch = str.match(/^([a-zA-Z][a-zA-Z0-9+.-]*):\/\/([^\/?#]*)([^?#]*)(\?[^#]*)?(#.*)?$/);
              if (absMatch) {
                return {
                  protocol: absMatch[1].toLowerCase() + ":",
                  host: absMatch[2],
                  pathname: absMatch[3] || "/",
                  search: absMatch[4] || "",
                  hash: absMatch[5] || ""
                };
              }
              if (!base) throw new TypeError("Invalid URL: " + str);
              var b = base instanceof URL ? base : new URL(base);
              if (str.startsWith("//")) {
                return parseRawUrl(b.protocol + str);
              }
              var path = b.pathname || "/";
              var qIdx = str.indexOf("?");
              var hIdx = str.indexOf("#");
              var relPath = str;
              var search = "";
              var hash = "";
              if (hIdx >= 0) {
                hash = relPath.slice(hIdx);
                relPath = relPath.slice(0, hIdx);
              }
              if (qIdx >= 0 && (hIdx < 0 || qIdx < hIdx)) {
                search = relPath.slice(qIdx);
                relPath = relPath.slice(0, qIdx);
              }
              var finalPath;
              if (!relPath) {
                finalPath = path;
              } else if (relPath.startsWith("/")) {
                finalPath = relPath;
              } else {
                var dir = path.slice(0, path.lastIndexOf("/") + 1);
                finalPath = dir + relPath;
              }
              var segs = finalPath.split("/"), norm = [];
              for (var i = 0; i < segs.length; i++) {
                if (segs[i] === "." || (segs[i] === "" && i > 0 && i < segs.length - 1)) continue;
                if (segs[i] === "..") { if (norm.length > 1) norm.pop(); }
                else norm.push(segs[i]);
              }
              var resolvedPath = norm.join("/") || "/";
              return {
                protocol: b.protocol,
                host: b.host,
                pathname: resolvedPath,
                search: search || (!relPath && !search ? b.search : ""),
                hash: hash
              };
            }

            function URL(input, base) {
              var p = parseRawUrl(input, base);
              this.protocol = p.protocol;
              this.host = p.host;
              var colon = p.host.indexOf(":");
              this.hostname = colon >= 0 ? p.host.slice(0, colon) : p.host;
              this.port = colon >= 0 ? p.host.slice(colon + 1) : "";
              this.origin = this.protocol + "//" + this.host;
              this.pathname = p.pathname;
              this.hash = p.hash;
              this.searchParams = new globalThis.URLSearchParams(p.search);
              var self = this;
              Object.defineProperty(this, "search", {
                get: function() {
                  var s = self.searchParams.toString();
                  return s ? "?" + s : "";
                },
                set: function(val) {
                  self.searchParams = new globalThis.URLSearchParams(String(val || ""));
                },
                enumerable: true
              });
              Object.defineProperty(this, "href", {
                get: function() {
                  return self.origin + self.pathname + self.search + self.hash;
                },
                enumerable: true
              });
            }
            URL.prototype.toString = function() { return this.href; };
            URL.prototype.toJSON = function() { return this.href; };
            globalThis.URL = URL;
          }

          if (typeof globalThis.TextEncoder === "undefined") {
            function TextEncoder() {}
            TextEncoder.prototype.encode = function(str) {
              var utf8 = unescape(encodeURIComponent(String(str)));
              var arr = new Uint8Array(utf8.length);
              for (var i = 0; i < utf8.length; i++) arr[i] = utf8.charCodeAt(i);
              return arr;
            };
            globalThis.TextEncoder = TextEncoder;
          }

          if (typeof globalThis.TextDecoder === "undefined") {
            function TextDecoder() {}
            TextDecoder.prototype.decode = function(buf) {
              if (!buf) return "";
              var bytes = buf instanceof Uint8Array ? buf : new Uint8Array(buf);
              var s = "";
              for (var i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
              return decodeURIComponent(escape(s));
            };
            globalThis.TextDecoder = TextDecoder;
          }

          if (typeof globalThis.btoa === "undefined") {
            var B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=";
            globalThis.btoa = function(input) {
              var str = String(input), out = "";
              for (var i = 0; i < str.length; i += 3) {
                var c1 = str.charCodeAt(i);
                var c2 = str.charCodeAt(i + 1);
                var c3 = str.charCodeAt(i + 2);
                var e1 = c1 >> 2;
                var e2 = ((c1 & 3) << 4) | (c2 >> 4);
                var e3 = isNaN(c2) ? 64 : (((c2 & 15) << 2) | (c3 >> 6));
                var e4 = isNaN(c3) ? 64 : (c3 & 63);
                out += B64.charAt(e1) + B64.charAt(e2) + B64.charAt(e3) + B64.charAt(e4);
              }
              return out;
            };
            globalThis.atob = function(input) {
              var str = String(input).replace(/=+$/, ""), out = "";
              for (var i = 0; i < str.length; i += 4) {
                var e1 = B64.indexOf(str.charAt(i));
                var e2 = B64.indexOf(str.charAt(i + 1));
                var e3 = B64.indexOf(str.charAt(i + 2));
                var e4 = B64.indexOf(str.charAt(i + 3));
                out += String.fromCharCode((e1 << 2) | (e2 >> 4));
                if (e3 !== 64 && e3 !== -1) out += String.fromCharCode(((e2 & 15) << 4) | (e3 >> 2));
                if (e4 !== 64 && e4 !== -1) out += String.fromCharCode(((e3 & 3) << 6) | e4);
              }
              return out;
            };
          }

          globalThis.fetchv2 = async function(url, headers, method, body, options) {
            var rawJson = await __nativeFetchV2(
              String(url),
              JSON.stringify(headers || {}),
              String(method || "GET"),
              body == null ? null : String(body),
              JSON.stringify(options || {})
            );
            var resp = JSON.parse(rawJson);
            resp.text = async function() { return resp.body; };
            resp.json = async function() { return JSON.parse(resp.body); };
            return resp;
          };

          globalThis.pagev2 = async function(task) {
            var rawJson = await __nativePageV2(JSON.stringify(task || {}));
            return JSON.parse(rawJson);
          };

          globalThis.reportProgress = async function(payload) {
            await __nativeReportProgress(JSON.stringify(payload == null ? null : payload));
            return { ok: true };
          };
        })();
    """.trimIndent()
}
