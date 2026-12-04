package com.aula.hub.bridge

/**
 * Generates the WebHID (navigator.hid) compatibility layer injected at document start
 * into Android WebView for https://hub.aulacn.com/.
 */
object WebHidPolyfill {

    const val BRIDGE_NAME = "__aulaHidBridge"

    fun buildDocumentStartScript(): String = """
        (function() {
          if (window.navigator && typeof window.navigator.hid === 'object' && window.navigator.hid !== null) {
            return;
          }

          var pending = new Map();
          var nextId = 1;
          var deviceCache = new Map();
          var hidListeners = { connect: new Set(), disconnect: new Set() };

          function toBase64(bufferSource) {
            var bytes;
            if (bufferSource instanceof ArrayBuffer) {
              bytes = new Uint8Array(bufferSource);
            } else if (ArrayBuffer.isView(bufferSource)) {
              bytes = new Uint8Array(bufferSource.buffer, bufferSource.byteOffset, bufferSource.byteLength);
            } else {
              bytes = new Uint8Array(0);
            }
            var bin = '';
            for (var i = 0; i < bytes.length; i++) {
              bin += String.fromCharCode(bytes[i]);
            }
            return btoa(bin);
          }

          function fromBase64(b64) {
            if (!b64) return new DataView(new ArrayBuffer(0));
            var bin = atob(b64);
            var bytes = new Uint8Array(bin.length);
            for (var i = 0; i < bin.length; i++) {
              bytes[i] = bin.charCodeAt(i);
            }
            return new DataView(bytes.buffer);
          }

          function callNative(method, params) {
            return new Promise(function(resolve, reject) {
              if (!window.$BRIDGE_NAME || typeof window.$BRIDGE_NAME.postMessage !== 'function') {
                reject(new Error('Root HIDRAW bridge is not attached.'));
                return;
              }
              var id = nextId++;
              pending.set(id, { resolve: resolve, reject: reject });
              window.$BRIDGE_NAME.postMessage(JSON.stringify({ id: id, method: method, params: params || {} }));
            });
          }

          function wrapDevice(meta) {
            var existing = deviceCache.get(meta.deviceId);
            if (existing) {
              existing.opened = !!meta.opened;
              existing.collections = meta.collections || existing.collections;
              return existing;
            }
            var inputListeners = new Set();
            var dev = {
              _deviceId: meta.deviceId,
              vendorId: meta.vendorId,
              productId: meta.productId,
              productName: meta.productName || '',
              opened: !!meta.opened,
              collections: meta.collections || [],
              oninputreport: null,
              open: function() {
                var self = this;
                return callNative('open', { deviceId: self._deviceId }).then(function() {
                  self.opened = true;
                });
              },
              close: function() {
                var self = this;
                return callNative('close', { deviceId: self._deviceId }).then(function() {
                  self.opened = false;
                });
              },
              sendReport: function(reportId, data) {
                return callNative('sendReport', {
                  deviceId: this._deviceId,
                  reportId: reportId | 0,
                  dataBase64: toBase64(data)
                });
              },
              sendFeatureReport: function(reportId, data) {
                return callNative('sendFeatureReport', {
                  deviceId: this._deviceId,
                  reportId: reportId | 0,
                  dataBase64: toBase64(data)
                });
              },
              receiveFeatureReport: function(reportId) {
                return callNative('receiveFeatureReport', {
                  deviceId: this._deviceId,
                  reportId: reportId | 0
                }).then(function(res) {
                  return fromBase64(res.dataBase64);
                });
              },
              addEventListener: function(type, fn) {
                if (type === 'inputreport' && typeof fn === 'function') {
                  inputListeners.add(fn);
                }
              },
              removeEventListener: function(type, fn) {
                if (type === 'inputreport') {
                  inputListeners.delete(fn);
                }
              },
              _emitInputReport: function(reportId, dataBase64) {
                var evt = {
                  type: 'inputreport',
                  device: this,
                  reportId: reportId,
                  data: fromBase64(dataBase64),
                  timeStamp: performance.now()
                };
                if (typeof this.oninputreport === 'function') {
                  try { this.oninputreport(evt); } catch (e) {}
                }
                inputListeners.forEach(function(fn) {
                  try { fn(evt); } catch (e) {}
                });
              }
            };
            deviceCache.set(meta.deviceId, dev);
            return dev;
          }

          if (window.$BRIDGE_NAME) {
            window.$BRIDGE_NAME.onmessage = function(event) {
              var msg;
              try {
                msg = JSON.parse(event.data);
              } catch (e) {
                return;
              }
              if (msg.id && pending.has(msg.id)) {
                var entry = pending.get(msg.id);
                pending.delete(msg.id);
                if (msg.error) {
                  entry.reject(new Error(msg.error));
                } else {
                  entry.resolve(msg.result || {});
                }
              }
            };
          }

          window.__aulaHidDispatch = function(eventType, payload) {
            if (eventType === 'inputreport') {
              var dev = deviceCache.get(payload.deviceId);
              if (dev) {
                dev._emitInputReport(payload.reportId, payload.dataBase64);
              }
            } else if (eventType === 'connect' || eventType === 'disconnect') {
              var hidDev = wrapDevice(payload);
              if (eventType === 'disconnect') hidDev.opened = false;
              var evt = { type: eventType, device: hidDev };
              var cbName = eventType === 'connect' ? 'onconnect' : 'ondisconnect';
              if (typeof hidObj[cbName] === 'function') {
                try { hidObj[cbName](evt); } catch (e) {}
              }
              hidListeners[eventType].forEach(function(fn) {
                try { fn(evt); } catch (e) {}
              });
            }
          };

          var hidObj = {
            onconnect: null,
            ondisconnect: null,
            getDevices: function() {
              return callNative('getDevices', {}).then(function(res) {
                return (res.devices || []).map(wrapDevice);
              });
            },
            requestDevice: function(options) {
              var filters = (options && Array.isArray(options.filters)) ? options.filters : [];
              return callNative('requestDevice', { filters: filters }).then(function(res) {
                return (res.devices || []).map(wrapDevice);
              });
            },
            addEventListener: function(type, fn) {
              if (hidListeners[type] && typeof fn === 'function') {
                hidListeners[type].add(fn);
              }
            },
            removeEventListener: function(type, fn) {
              if (hidListeners[type]) {
                hidListeners[type].delete(fn);
              }
            }
          };

          try {
            Object.defineProperty(window.navigator, 'hid', {
              value: hidObj,
              configurable: false,
              enumerable: true,
              writable: false
            });
          } catch (e) {
            window.navigator.hid = hidObj;
          }
        })();
    """.trimIndent()
}
