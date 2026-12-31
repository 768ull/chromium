export function assert(condition: unknown, message = 'Chromium Dino assertion failed'): asserts condition {
  if (!condition) {
    throw new Error(message);
  }
}