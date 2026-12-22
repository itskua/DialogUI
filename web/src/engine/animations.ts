import type { LoopMode } from './types';

export function frameIndex(
  tick: number,
  frameCount: number,
  ticksPerFrame: number,
  mode: LoopMode = 'LOOP'
): number {
  if (frameCount <= 1) return 0;
  const tpf = ticksPerFrame < 1 ? 1 : Math.trunc(ticksPerFrame);
  const safeTick = tick < 0 ? 0 : Math.trunc(tick);
  const step = Math.floor(safeTick / tpf);
  if (mode === 'ONCE') {
    return Math.min(step, frameCount - 1);
  }
  if (mode === 'PING_PONG') {
    const period = 2 * (frameCount - 1);
    const pos = step % period;
    return pos < frameCount ? pos : period - pos;
  }
  return step % frameCount;
}

export function cycleColor(
  colors: readonly number[],
  tick: number,
  ticksPerFrame: number,
  mode: LoopMode = 'LOOP'
): number {
  if (!colors || colors.length === 0) return 0;
  return colors[frameIndex(tick, colors.length, ticksPerFrame, mode)] & 0xffffff;
}

export function isEntered(tick: number, enterDelay: number): boolean {
  return tick >= Math.max(0, enterDelay);
}

export function typewriter(
  text: string,
  tick: number,
  startTick: number,
  charsPerTick: number
): string {
  if (!text) return '';
  const start = Math.max(0, startTick);
  if (tick < start) return '';
  const rate = Math.max(1, charsPerTick);
  const elapsedFrames = tick - start + 1;
  const visible = Math.min(text.length, Math.max(0, elapsedFrames * rate));
  return visible >= text.length ? text : text.slice(0, visible);
}

export function typewriterFrames(length: number, startTick: number, charsPerTick: number): number {
  if (length <= 0) return Math.max(0, startTick);
  const rate = Math.max(1, charsPerTick);
  const steps = Math.floor((length + rate - 1) / rate);
  return Math.max(0, startTick) + Math.max(0, steps - 1);
}

export function parseLoopMode(raw: string | null | undefined): LoopMode {
  if (!raw) return 'LOOP';
  const s = raw.trim().toLowerCase();
  if (s === 'ping_pong' || s === 'pingpong' || s === 'ping-pong') return 'PING_PONG';
  if (s === 'once') return 'ONCE';
  return 'LOOP';
}
