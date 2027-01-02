import type { NextConfig } from "next";

const dev = process.env.NODE_ENV === "development";
const api = (process.env.NEXT_PUBLIC_ZEKEY_API_BASE_URL ?? "http://localhost:8081").replace(/\/$/, "");
const google = "https://accounts.google.com/gsi/";

// Security headers on every page. The CSP allows this origin, the backend API and Google Identity Services (the
// sign-in button: script, style, iframe and its calls). 'unsafe-inline' scripts are needed by the Next.js bootstrap and
// the small error reporter in app/layout.tsx; development also needs 'unsafe-eval' and the hot-reload websocket.
const csp = [
  "default-src 'self'",
  `script-src 'self' 'unsafe-inline'${dev ? " 'unsafe-eval'" : ""} ${google}client`,
  `style-src 'self' 'unsafe-inline' ${google}style`,
  `frame-src ${google}`,
  `connect-src 'self' ${api} ${google}${dev ? " ws: wss:" : ""}`,
  "img-src 'self' data: blob: https://*.googleusercontent.com",
  "font-src 'self' data:",
  "object-src 'none'",
  "base-uri 'self'",
  "form-action 'self'",
  "frame-ancestors 'none'",
].join("; ");

const securityHeaders = [
  { key: "Content-Security-Policy", value: csp },
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "X-Frame-Options", value: "DENY" },
  // Google's sign-in needs the origin as referrer; nothing more leaves the console
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  // the Google sign-in popup must be able to report back to this window
  { key: "Cross-Origin-Opener-Policy", value: "same-origin-allow-popups" },
  { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=(), payment=()" },
];

const nextConfig: NextConfig = {
  // The container image (admin-web/Dockerfile) sets ADMIN_WEB_STANDALONE=1 to get a self-contained server.js; a plain
  // `npm run build && npm start` keeps the default output.
  ...(process.env.ADMIN_WEB_STANDALONE === "1" ? { output: "standalone" as const } : {}),
  poweredByHeader: false,
  async headers() {
    return [{ source: "/:path*", headers: securityHeaders }];
  },
  // Dev only: without this, opening the console at 127.0.0.1 or a LAN address (the "Network" URL Next prints, or an IDE
  // preview) loads the HTML but blocks its scripts, so the page never starts.
  allowedDevOrigins: ["127.0.0.1", "192.168.*.*", "10.*.*.*", "172.*.*.*"],
  experimental: {
    // Off: when on, `next dev` adds a block to AGENTS.md telling AI agents to send feedback to Next.js.
    agentFeedback: false,
  },
  cacheComponents: true,
  partialPrefetching: true,
  turbopack: {
    rules: {
      "*.css": {
        loaders: ["@tailwindcss/turbopack"],
        as: "*.css",
      },
    },
  },
};

export default nextConfig;
