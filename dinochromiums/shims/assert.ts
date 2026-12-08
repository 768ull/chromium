// Small compatibility shim for the Chromium assert module used by Dino Runner.
export function assert(condition: unknown, message?: string): asserts condition {
    if (!condition) {
        throw new Error(message || "Chromium Dino game assertion failed");
    }
}
