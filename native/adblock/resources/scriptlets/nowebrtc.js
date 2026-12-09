function noWebrtc() {
  var noop = function () {};
  var Fake = function () {
    return {
      close: noop,
      createDataChannel: function () { return { close: noop, send: noop }; },
      createOffer: function () { return Promise.reject(new Error('blocked')); },
      createAnswer: function () { return Promise.reject(new Error('blocked')); },
      setLocalDescription: function () { return Promise.resolve(); },
      setRemoteDescription: function () { return Promise.resolve(); },
      addIceCandidate: function () { return Promise.resolve(); },
      addEventListener: noop,
      removeEventListener: noop,
      getStats: function () { return Promise.resolve(new Map()); },
    };
  };
  Fake.generateCertificate = function () { return Promise.reject(new Error('blocked')); };
  ['RTCPeerConnection', 'webkitRTCPeerConnection', 'mozRTCPeerConnection'].forEach(function (name) {
    if (name in window) {
      try { Object.defineProperty(window, name, { value: Fake, configurable: true, writable: true }); } catch (e) {}
    }
  });
}
