import { expect, test } from '@playwright/test';
import { decodeSignal, type Signal } from '../src/protocol';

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

test('displays advancing synthetic frames, changes orientation, and stops', async ({ page, context }) => {
  await page.addInitScript(() => {
    window.RTCPeerConnection = class extends window.RTCPeerConnection {
      constructor(config?: RTCConfiguration) {
        super(config);
        this.addEventListener('icegatheringstatechange', () => {
          if (this.iceGatheringState !== 'complete') return;
          const candidate = new RTCIceCandidate({ candidate: '', sdpMid: this.getTransceivers()[0].mid, sdpMLineIndex: 0 });
          this.dispatchEvent(new RTCPeerConnectionIceEvent('icecandidate', { candidate }));
          document.documentElement.dataset.iceGathered = 'true';
        });
      }
    };
  });
  const sender = await context.newPage();
  await sender.route('**/status', (route) => route.fulfill({ status: 503 }));
  await sender.goto('/');
  await sender.evaluate(() => {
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
  });
  await page.route('**/status', (route) => route.fulfill({ json: { version: 1, requiresCode: false } }));
  let joins = 0;
  let stopped = false;
  await page.routeWebSocket('**/signal', (socket) => {
    socket.onMessage(async (raw) => {
      const message = decodeSignal(String(raw));
      expect(message, `Invalid signaling frame: ${String(raw)}`).not.toBeNull();
      if (message?.kind === 'join') {
        joins++;
        socket.send(JSON.stringify({ version: 1, kind: 'peer-ready', token: 'viewer-token' }));
      } else if (message?.kind === 'offer') {
        const sdp = await sender.evaluate(async (offer) => {
          const canvas = document.querySelector<HTMLCanvasElement>('#synthetic')!;
          const [track] = canvas.captureStream(30).getVideoTracks();
          const peer = new RTCPeerConnection({ iceServers: [] });
          await peer.setRemoteDescription({ type: 'offer', sdp: offer });
          const [transceiver] = peer.getTransceivers();
          await transceiver.sender.replaceTrack(track);
          transceiver.direction = 'sendonly';
          const gathered = new Promise<void>((resolve) => {
            peer.onicegatheringstatechange = () => {
              if (peer.iceGatheringState === 'complete') resolve();
            };
          });
          await peer.setLocalDescription(await peer.createAnswer());
          await gathered;
          return peer.localDescription!.sdp;
        }, message.sdp);
        const answer: Signal = { version: 1, kind: 'answer', sdp };
        socket.send(JSON.stringify(answer));
      } else if (message?.kind === 'peer-left') {
        stopped = true;
        socket.send(JSON.stringify({ version: 1, kind: 'peer-left' }));
      }
    });
  });
  await page.goto('/');
  const video = page.locator('video');
  await expect(page.locator('html')).toHaveAttribute('data-ice-gathered', 'true');
  await expect(page.getByRole('status')).toHaveText('Connected');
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
