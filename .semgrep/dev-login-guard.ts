import Credentials from "next-auth/providers/credentials";

const localUrl = true;
const ssoEnabled = false;
const providers: unknown[] = [];

// ok: dev-login-runtime-only-guard
export const devLoginEnabled =
  process.env.NODE_ENV !== "production" && process.env.AUTH_DEV_LOGIN === "true" && !ssoEnabled && localUrl;

// ruleid: dev-login-runtime-only-guard
export const flagOnly = process.env.AUTH_DEV_LOGIN === "true" && !ssoEnabled;

// ruleid: dev-login-runtime-only-guard, runtime-only-node-env-check
const viaBracket = process.env["NODE_ENV"] !== "production" && process.env.AUTH_DEV_LOGIN === "true";

if (devLoginEnabled) {
  // ok: dev-login-provider-unguarded
  providers.push(Credentials({ id: "dev", credentials: {}, authorize: async () => null }));
}

// ok: dev-login-provider-unguarded
const conditional = devLoginEnabled ? [Credentials({ id: "dev", credentials: {} })] : [];

if (flagOnly) {
  // ruleid: dev-login-provider-unguarded
  providers.push(Credentials({ id: "dev", credentials: {}, authorize: async () => null }));
}

// ruleid: dev-login-provider-unguarded
providers.push(Credentials({ id: "backdoor", credentials: {} }));

// ruleid: runtime-only-node-env-check
const mode = process.env["NODE_ENV"];

// ruleid: runtime-only-node-env-check
const { NODE_ENV } = process.env;

// ok: runtime-only-node-env-check
const direct = process.env.NODE_ENV === "production";

export { viaBracket, conditional, mode, NODE_ENV, direct };
