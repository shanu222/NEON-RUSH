/**
 * Optional bridge to the Android app shell. In a browser none of this exists
 * and every call is a no-op, so the web build behaves exactly as before.
 *
 * The shell injects `window.NeonRushNative` and may call
 * `window.NeonRushBack()` when the system Back button is pressed.
 */

interface NativeBridge {
  /** Reports the current game state (menu, ready, playing, paused, gameover). */
  onState?(state: string): void;
  /** Short vibration, in milliseconds. */
  haptic?(ms: number): void;
}

type BridgeWindow = Window & { NeonRushNative?: NativeBridge; NeonRushBack?: () => boolean };

function bridge(): NativeBridge | null {
  return typeof window === 'undefined' ? null : ((window as BridgeWindow).NeonRushNative ?? null);
}

export function isNativeApp(): boolean {
  return bridge() !== null;
}

export function notifyState(state: string): void {
  try {
    bridge()?.onState?.(state);
  } catch {
    // The shell is optional; never let it break the game.
  }
}

export function haptic(ms: number): void {
  try {
    bridge()?.haptic?.(ms);
  } catch {
    // ignore
  }
}

/** `handler` returns true when it consumed Back; false lets the app close. */
export function registerBackHandler(handler: () => boolean): void {
  if (typeof window === 'undefined') return;
  (window as BridgeWindow).NeonRushBack = () => {
    try {
      return handler();
    } catch {
      return false;
    }
  };
}
