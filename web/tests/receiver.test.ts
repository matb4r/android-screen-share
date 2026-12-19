// @vitest-environment jsdom
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { beforeEach, expect, test } from 'vitest';
import { createReceiverView } from '../src/receiver';

beforeEach(() => {
  const page = readFileSync(resolve('src/index.html'), 'utf8');
  document.body.innerHTML = new DOMParser().parseFromString(page, 'text/html').body.innerHTML;
});

test('shows remote video, connection status, and a stop control', () => {
  const view = createReceiverView(document);
  const stream = {} as MediaStream;
  view.showStream(stream);
  view.setStatus('Connected');

  expect(document.querySelector('video')?.srcObject).toBe(stream);
  expect(document.querySelector('[role="status"]')?.textContent).toBe('Connected');
  expect(document.querySelector('button')?.textContent).toBe('Stop');

  document.querySelector('button')?.click();
  expect(document.querySelector('video')?.srcObject).toBeNull();
  expect(document.querySelector('[role="status"]')?.textContent).toBe('Stopped');
});
