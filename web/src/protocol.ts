export type Signal = { version: 1 } & (
  | { kind: 'join'; code?: string; token?: string }
  | { kind: 'offer' | 'answer'; sdp: string }
  | { kind: 'ice-candidate'; candidate: string; sdpMid: string; sdpMLineIndex: number }
  | { kind: 'peer-ready'; token: string }
  | { kind: 'peer-left' }
  | { kind: 'error'; reason: string }
);

export function decodeSignal(raw: string): Signal | null {
  if (raw.length > 65_536) return null;
  let value: unknown;
  try {
    value = JSON.parse(raw);
  } catch {
    return null;
  }
  if (typeof value !== 'object' || value === null || Array.isArray(value)) return null;
  const message = value as Record<string, unknown>;
  if (message.version !== 1) return null;
  switch (message.kind) {
    case 'join':
      if (('code' in message && typeof message.code !== 'string') ||
          ('token' in message && typeof message.token !== 'string') ||
          ('code' in message && 'token' in message)) return null;
      break;
    case 'offer':
    case 'answer':
      if (!nonBlank(message.sdp)) return null;
      break;
    case 'ice-candidate':
      if (!nonBlank(message.candidate) || typeof message.sdpMid !== 'string' ||
          typeof message.sdpMLineIndex !== 'number' ||
          !Number.isInteger(message.sdpMLineIndex) || message.sdpMLineIndex < 0 ||
          message.sdpMLineIndex > 2_147_483_647) return null;
      break;
    case 'peer-ready':
      if (!nonBlank(message.token)) return null;
      break;
    case 'error':
      if (!nonBlank(message.reason)) return null;
      break;
    case 'peer-left':
      break;
    default:
      return null;
  }
  return message as Signal;
}

function nonBlank(value: unknown): value is string {
  return typeof value === 'string' && value.trim().length > 0;
}
