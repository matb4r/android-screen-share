import { decodeSignal, type Signal } from './protocol';
import { createReceiverView } from './receiver';

const form = document.querySelector('form')!;
const input = document.querySelector<HTMLInputElement>('#pairing-code')!;
const joinButton = form.querySelector('button')!;
const storageKey = 'lan-screen-share-reconnect';
const stopKey = 'lan-screen-share-stop';
let token: string | null = sessionStorage.getItem(storageKey);
let socket: WebSocket | null = null;
let peer: RTCPeerConnection | null = null;
let retry: number | undefined;
let iceRetry: number | undefined;
let stopped = false;
let stopRequested = token !== null && sessionStorage.getItem(stopKey) === 'pending';
let requiresCode = false;

const view = createReceiverView(document, () => {
  stopRequested = true;
  sessionStorage.setItem(stopKey, 'pending');
  view.clearStream();
  view.setCanStop(false);
  if (socket?.readyState === WebSocket.OPEN) {
    send(socket, { version: 1, kind: 'peer-left' });
    view.setStatus('Stopping the share…');
  } else {
    view.setStatus('Waiting for Android to reconnect and stop. You can also stop on Android.');
  }
});

form.addEventListener('submit', (event) => {
  event.preventDefault();
  joinButton.disabled = true;
  connect(input.value);
});

void loadHost();

async function loadHost() {
  try {
    const response = await fetch('/status', { cache: 'no-store', signal: AbortSignal.timeout(6000) });
    if (!response.ok) throw new Error('Status unavailable');
    const status = await response.json();
    if (status.version !== 1 || typeof status.requiresCode !== 'boolean') throw new Error('Incompatible host');
    requiresCode = status.requiresCode;
    if (requiresCode && !token) {
      requestCode('Enter the pairing code shown on Android');
    } else {
      connect();
    }
  } catch {
    if (stopRequested) {
      view.setStatus('Waiting for Android to reconnect and stop. You can also stop on Android.');
      retry = window.setTimeout(() => void loadHost(), 1500);
    } else {
      view.setStatus('Receiver unavailable. Check the Wi-Fi network and reload the URL shown on Android.');
    }
  }
}

function requestCode(message: string) {
  view.setStatus(message);
  form.hidden = false;
  joinButton.disabled = false;
  input.focus();
}

function send(connection: WebSocket, message: Signal) {
  connection.send(JSON.stringify(message));
}

function closeConnection() {
  clearTimeout(iceRetry);
  const oldSocket = socket;
  socket = null;
  oldSocket?.close();
  const oldPeer = peer;
  peer = null;
  oldPeer?.close();
  view.clearStream();
}

function reconnect() {
  closeConnection();
  if (stopped) return;
  if (token) {
    view.setStatus(stopRequested
      ? 'Waiting for Android to reconnect and stop. You can also stop on Android.'
      : 'Connection lost. Reconnecting…');
    retry = window.setTimeout(() => connect(), 1500);
  } else {
    view.setStatus('Receiver unavailable. Check the sender and reload this page.');
    if (requiresCode) joinButton.disabled = false;
  }
}

function connect(code?: string) {
  clearTimeout(retry);
  closeConnection();
  const url = new URL('/signal', location.href);
  url.protocol = 'ws:';
  const connection = new WebSocket(url);
  socket = connection;
  if (!stopRequested) view.setStatus(token ? 'Reconnecting…' : 'Connecting…');
  const remoteIce: RTCIceCandidateInit[] = [];
  let work = Promise.resolve();
  connection.onopen = () => send(connection, {
    version: 1, kind: 'join', ...(token ? { token } : code ? { code } : {}),
  });
  connection.onclose = () => {
    if (socket === connection) reconnect();
  };
  connection.onmessage = ({ data }) => {
    work = work.then(async () => {
      if (socket !== connection) return;
      const message = typeof data === 'string' ? decodeSignal(data) : null;
      if (!message) throw new Error('Invalid signaling message');
      switch (message.kind) {
        case 'peer-ready':
          token = message.token;
          sessionStorage.setItem(storageKey, token);
          form.hidden = true;
          view.setCanStop(!stopRequested);
          if (stopRequested) {
            send(connection, { version: 1, kind: 'peer-left' });
            view.setStatus('Stopping the share…');
          } else {
            view.setStatus('Waiting for Android to share its screen');
            await startPeer(connection);
          }
          break;
        case 'answer':
          if (!peer) throw new Error('No peer for answer');
          await peer.setRemoteDescription({ type: 'answer', sdp: message.sdp });
          for (const candidate of remoteIce.splice(0)) await peer.addIceCandidate(candidate);
          break;
        case 'ice-candidate': {
          const candidate = {
            candidate: message.candidate, sdpMid: message.sdpMid, sdpMLineIndex: message.sdpMLineIndex,
          };
          if (peer?.remoteDescription) await peer.addIceCandidate(candidate);
          else if (remoteIce.length < 128) remoteIce.push(candidate);
          break;
        }
        case 'peer-left':
          stopFromSender();
          break;
        case 'error':
          handleError(message.reason);
          break;
        default:
          throw new Error('Unexpected signaling message');
      }
    }).catch(() => {
      if (socket === connection) {
        closeConnection();
        view.setCanStop(false);
        view.setStatus('Unable to start video. Stop sharing on Android and start a new session.');
      }
    });
  };
}

function stopFromSender() {
  stopped = true;
  closeConnection();
  sessionStorage.removeItem(storageKey);
  sessionStorage.removeItem(stopKey);
  view.setCanStop(false);
  view.setStatus(stopRequested ? 'Stopped' : 'The Android sender ended the share');
}

function handleError(reason: string) {
  if (reason === 'receiver-busy' && token) {
    reconnect();
    return;
  }
  closeConnection();
  view.setCanStop(false);
  if (reason === 'invalid-code') {
    requestCode('Incorrect pairing code. Try again.');
  } else if (reason === 'session-ended') {
    stopFromSender();
  } else {
    view.setStatus(reason === 'receiver-busy' ? 'Another receiver is connected' : 'The sender rejected this connection');
  }
}

async function startPeer(connection: WebSocket) {
  const rtc = new RTCPeerConnection({ iceServers: [] });
  peer = rtc;
  rtc.addTransceiver('video', { direction: 'recvonly' });
  rtc.onicecandidate = ({ candidate }) => {
    // An empty candidate marks the end of ICE gathering. V1 only carries candidate lines.
    if (connection !== socket || !candidate?.candidate.trim() || candidate.sdpMid === null || candidate.sdpMLineIndex === null) return;
    send(connection, {
      version: 1, kind: 'ice-candidate', candidate: candidate.candidate,
      sdpMid: candidate.sdpMid, sdpMLineIndex: candidate.sdpMLineIndex,
    });
  };
  rtc.ontrack = ({ track }) => {
    if (connection !== socket || stopRequested) return;
    view.showStream(new MediaStream([track]));
  };
  rtc.onconnectionstatechange = () => {
    if (connection !== socket || stopRequested) return;
    clearTimeout(iceRetry);
    if (rtc.connectionState === 'connected') {
      view.setStatus('Connected');
    } else if (rtc.connectionState === 'failed') {
      reconnect();
    } else if (rtc.connectionState === 'disconnected') {
      view.setStatus('Video interrupted. Reconnecting…');
      iceRetry = window.setTimeout(reconnect, 4000);
    }
  };
  const offer = await rtc.createOffer();
  await rtc.setLocalDescription(offer);
  if (connection === socket) {
    send(connection, { version: 1, kind: 'offer', sdp: offer.sdp! });
  }
}
