/**
 * Calling a Durable Object, and retrying the one failure that is safe to retry.
 *
 * A stub's `fetch` can throw for reasons that are Cloudflare's and not ours: "internal error;
 * reference = …" (Sentry VINTO-3A, 2026-11-30, with no deploy near it), a network blip between
 * the Worker and the object. Cloudflare marks those `retryable`, and says to retry them, with a
 * new stub, when the call is idempotent; one marked `overloaded` must not be retried, since
 * more requests are what overloaded it
 * (https://developers.cloudflare.com/durable-objects/best-practices/error-handling/).
 *
 * One retry, after a short jittered pause. A second failure is thrown as it was, so the
 * Worker's catch still reports it: a retry that hid a lasting outage would be worse than none.
 *
 * Only for idempotent calls. The caller passes a function that makes the request, because a
 * Request's body can be read once, and a function that gets the stub, because a stub that
 * threw may stay broken.
 */

/** Whether Cloudflare says this failure may be retried. */
export function isRetryable(error) {
  return error?.retryable === true && error?.overloaded !== true;
}

const pause = () => new Promise((resolve) => setTimeout(resolve, 50 + Math.random() * 50));

export async function callObject(getStub, makeRequest, { attempts = 2, sleep = pause } = {}) {
  for (let attempt = 1; ; attempt++) {
    try {
      return await getStub().fetch(makeRequest());
    } catch (error) {
      if (attempt >= attempts || !isRetryable(error)) throw error;
      await sleep();
    }
  }
}
