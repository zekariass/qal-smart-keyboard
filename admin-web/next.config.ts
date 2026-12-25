import type { NextConfig } from "next";

const nextConfig: NextConfig = {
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
