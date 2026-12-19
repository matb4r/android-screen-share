import { expect, test } from '@playwright/test';
import { decodeSignal, type Signal } from '../src/protocol';

function addSyntheticCanvas() {
  const canvas = document.createElement('canvas');
  canvas.width = 320;
  canvas.height = 180;
  canvas.id = 'synthetic';
  document.body.append(canvas);
  const graphics = canvas.getContext('2d')!;
  const paint = () => {
    graphics.fillStyle = `hsl(${Math.round(performance.now() / 4) % 360} 80% 60%)`;
    graphics.fillRect(0, 0, canvas.width, canvas.height);
  };
  paint();
  setInterval(paint, 30);
}

test('rejects a wrong code and rejoins with the same token after a disconnect', async ({ page }) => {
  await page.route('**/status', (route) => route.fulfill({ json: { version: 1, requiresCode: true } }));
  let connections = 0;
  let receivedReconnect = false;
  await page.routeWebSocket('**/signal', (socket) => {
    connections++;
    const attempt = connections;
    socket.onMessage((raw) => {
      const message = decodeSignal(String(raw));
      if (message?.kind === 'join') {
        if (attempt === 1) {
          expect(message.code).toBe('654321');
          socket.send(JSON.stringify({ version: 1, kind: 'error', reason: 'invalid-code' }));
        } else {
          if (attempt === 2) expect(message.code).toBe('012345');
          if (attempt === 3) receivedReconnect = message.token === 'viewer-token' && !message.code;
          socket.send(JSON.stringify({ version: 1, kind: 'peer-ready', token: 'viewer-token' }));
        }
      }
      if (message?.kind === 'offer' && attempt === 2) void socket.close();
      if (message?.kind === 'offer' && attempt === 3) {
        socket.send(JSON.stringify({ version: 1, kind: 'peer-left' }));
      }
    });
  });
  await page.goto('/');
  const input = page.getByLabel('Pairing code');
  await input.fill('654321');
  await page.getByRole('button', { name: 'Join' }).click();
  await expect(page.getByRole('status')).toHaveText('Incorrect pairing code. Try again.');
  await input.fill('012345');
  await page.getByRole('button', { name: 'Join' }).click();
  await expect(page.getByRole('status')).toHaveText('The Android sender ended the share');
  expect(receivedReconnect).toBe(true);
});

test('labels an unavailable host', async ({ page }) => {
  await page.route('**/status', (route) => route.fulfill({ status: 503 }));
  await page.goto('/');
  await expect(page.getByRole('status')).toContainText('Receiver unavailable');
});

test('reports a busy receiver without requesting a code', async ({ page }) => {
  await page.route('**/status', (route) => route.fulfill({ json: { version: 1, requiresCode: false } }));
  await page.routeWebSocket('**/signal', (socket) => {
    socket.onMessage((raw) => {
      expect(decodeSignal(String(raw))).toEqual({ version: 1, kind: 'join' });
      socket.send(JSON.stringify({ version: 1, kind: 'error', reason: 'receiver-busy' }));
    });
  });
  await page.goto('/');
  await expect(page.getByRole('status')).toHaveText('Another receiver is connected');
  await expect(page.getByLabel('Pairing code')).toBeHidden();
});

test('displays advancing synthetic frames, changes orientation, and stops', async ({ page, context, browserName }) => {
  test.skip(browserName === 'webkit' && process.env.GITHUB_ACTIONS === 'true',
    'Hosted WebKit uses the separate playback test because local peer connectivity is unavailable.');
  await page.addInitScript(() => {
    window.RTCPeerConnection = class extends window.RTCPeerConnection {
      async setLocalDescription(description?: RTCLocalSessionDescriptionInit) {
        await super.setLocalDescription(description);
        // Exercise the empty-candidate filter independently of the runner's gathering time.
        const candidate = new RTCIceCandidate({ candidate: '', sdpMid: this.getTransceivers()[0].mid, sdpMLineIndex: 0 });
        this.dispatchEvent(new RTCPeerConnectionIceEvent('icecandidate', { candidate }));
        document.documentElement.dataset.endOfCandidatesTested = 'true';
      }
    };
  });
  const sender = await context.newPage();
  let sendToReceiver: ((message: Signal) => void) | undefined;
  await sender.exposeFunction('sendSyntheticIce', (message: Signal) => sendToReceiver?.(message));
  await sender.route('**/status', (route) => route.fulfill({ status: 503 }));
  await sender.goto('/');
  await sender.evaluate(addSyntheticCanvas);
  const senderPeer = await sender.evaluateHandle(() => {
    const peer = new RTCPeerConnection({ iceServers: [] });
    const { sendSyntheticIce } = window as typeof window & { sendSyntheticIce: (message: Signal) => Promise<void> };
    peer.onicecandidate = ({ candidate }) => {
      if (!candidate?.candidate || candidate.sdpMid === null || candidate.sdpMLineIndex === null) return;
      void sendSyntheticIce({
        version: 1, kind: 'ice-candidate', candidate: candidate.candidate,
        sdpMid: candidate.sdpMid, sdpMLineIndex: candidate.sdpMLineIndex,
      });
    };
    return peer;
  });
  await page.route('**/status', (route) => route.fulfill({ json: { version: 1, requiresCode: false } }));
  const pendingCandidates: RTCIceCandidateInit[] = [];
  let offerAccepted = false;
  let joins = 0;
  let stopped = false;
  await page.routeWebSocket('**/signal', (socket) => {
    sendToReceiver = (message) => socket.send(JSON.stringify(message));
    socket.onMessage(async (raw) => {
      const message = decodeSignal(String(raw));
      expect(message, `Invalid signaling frame: ${String(raw)}`).not.toBeNull();
      if (message?.kind === 'join') {
        joins++;
        socket.send(JSON.stringify({ version: 1, kind: 'peer-ready', token: 'viewer-token' }));
      } else if (message?.kind === 'offer') {
        const sdp = await senderPeer.evaluate(async (peer, offer) => {
          const canvas = document.querySelector<HTMLCanvasElement>('#synthetic')!;
          const [track] = canvas.captureStream(30).getVideoTracks();
          await peer.setRemoteDescription({ type: 'offer', sdp: offer });
          const [transceiver] = peer.getTransceivers();
          await transceiver.sender.replaceTrack(track);
          transceiver.direction = 'sendonly';
          await peer.setLocalDescription(await peer.createAnswer());
          return peer.localDescription!.sdp;
        }, message.sdp);
        sendToReceiver?.({ version: 1, kind: 'answer', sdp });
        offerAccepted = true;
        await senderPeer.evaluate(async (peer, candidates) => {
          for (const candidate of candidates) await peer.addIceCandidate(candidate);
        }, pendingCandidates.splice(0));
      } else if (message?.kind === 'ice-candidate') {
        const { candidate, sdpMid, sdpMLineIndex } = message;
        const remoteCandidate = { candidate, sdpMid, sdpMLineIndex };
        if (offerAccepted) {
          await senderPeer.evaluate((peer, candidate) => peer.addIceCandidate(candidate), remoteCandidate);
        } else {
          pendingCandidates.push(remoteCandidate);
        }
      } else if (message?.kind === 'peer-left') {
        stopped = true;
        socket.send(JSON.stringify({ version: 1, kind: 'peer-left' }));
      }
    });
  });
  await page.goto('/');
  const video = page.locator('video');
  await expect(page.locator('html')).toHaveAttribute('data-end-of-candidates-tested', 'true');
  await expect(page.getByRole('status')).toHaveText('Connected', { timeout: 15_000 });
  await expect.poll(() => video.evaluate((element) => (element as HTMLVideoElement).currentTime)).toBeGreaterThan(0.25);
  await expect.poll(() => video.evaluate((element) => (element as HTMLVideoElement).videoWidth)).toBe(320);
  await sender.evaluate(() => {
    const canvas = document.querySelector<HTMLCanvasElement>('#synthetic')!;
    canvas.width = 180;
    canvas.height = 320;
  });
  await expect.poll(() => video.evaluate((element) => (element as HTMLVideoElement).videoHeight)).toBe(320);
  await page.getByRole('button', { name: 'Stop' }).click();
  await expect.poll(() => stopped).toBe(true);
  await expect(page.getByRole('status')).toHaveText('Stopped');
  await expect.poll(() => video.evaluate((element) => (element as HTMLVideoElement).srcObject)).toBeNull();
  expect(joins).toBe(1);
});

test('plays a local video track, changes orientation, and stops in WebKit', async ({ page, browserName }) => {
  test.skip(browserName !== 'webkit', 'Chromium and Firefox cover this through a real peer connection.');
  await page.addInitScript(() => {
    window.RTCPeerConnection = class extends window.RTCPeerConnection {
      private track?: MediaStreamTrack;

      get connectionState(): RTCPeerConnectionState {
        return this.track ? 'connected' : 'new';
      }

      async setLocalDescription() {}

      async setRemoteDescription() {
        const canvas = document.querySelector<HTMLCanvasElement>('#synthetic')!;
        [this.track] = canvas.captureStream(30).getVideoTracks();
        this.dispatchEvent(Object.assign(new Event('track'), { track: this.track }));
        this.dispatchEvent(new Event('connectionstatechange'));
      }

      close() {
        this.track?.stop();
        super.close();
      }
    };
  });
  await page.route('**/status', async (route) => {
    await page.evaluate(addSyntheticCanvas);
    await route.fulfill({ json: { version: 1, requiresCode: false } });
  });
  await page.routeWebSocket('**/signal', (socket) => {
    socket.onMessage((raw) => {
      const message = decodeSignal(String(raw));
      if (message?.kind === 'join') {
        socket.send(JSON.stringify({ version: 1, kind: 'peer-ready', token: 'viewer-token' }));
      } else if (message?.kind === 'offer') {
        socket.send(JSON.stringify({ version: 1, kind: 'answer', sdp: 'v=0\r\n' }));
      } else if (message?.kind === 'peer-left') {
        socket.send(JSON.stringify({ version: 1, kind: 'peer-left' }));
      }
    });
  });

  await page.goto('/');
  const video = page.locator('video');
  await expect(page.getByRole('status')).toHaveText('Connected');
  await expect.poll(() => video.evaluate((element) => (element as HTMLVideoElement).currentTime)).toBeGreaterThan(0.25);
  await expect.poll(() => video.evaluate((element) => (element as HTMLVideoElement).videoWidth)).toBe(320);
  await page.locator('#synthetic').evaluate((canvas: HTMLCanvasElement) => {
    canvas.width = 180;
    canvas.height = 320;
  });
  await expect.poll(() => video.evaluate((element) => (element as HTMLVideoElement).videoHeight)).toBe(320);
  await page.getByRole('button', { name: 'Stop' }).click();
  await expect(page.getByRole('status')).toHaveText('Stopped');
  await expect.poll(() => video.evaluate((element) => (element as HTMLVideoElement).srcObject)).toBeNull();
});

test('delivers Stop after reconnect without abandoning the share', async ({ page }) => {
  await page.route('**/status', (route) => route.fulfill({ json: { version: 1, requiresCode: false } }));
  let connections = 0;
  let receivedStop = false;
  await page.routeWebSocket('**/signal', (socket) => {
    const attempt = ++connections;
    socket.onMessage((raw) => {
      const message = decodeSignal(String(raw));
      if (message?.kind === 'join') {
        if (attempt > 1) expect(message.token).toBe('viewer-token');
        socket.send(JSON.stringify({ version: 1, kind: 'peer-ready', token: 'viewer-token' }));
      } else if (message?.kind === 'offer' && attempt === 1) {
        void socket.close();
      } else if (message?.kind === 'peer-left') {
        receivedStop = attempt > 1;
        socket.send(JSON.stringify({ version: 1, kind: 'peer-left' }));
      }
    });
  });
  await page.goto('/');
  await expect(page.getByRole('status')).toContainText('Connection lost');
  await page.getByRole('button', { name: 'Stop' }).click();
  await expect(page.getByRole('status')).toHaveText('Stopped');
  expect(receivedStop).toBe(true);
});
