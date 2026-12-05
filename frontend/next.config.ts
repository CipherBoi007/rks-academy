import type { NextConfig } from "next";

const isProd = process.env.NODE_ENV === "production";

/**
 * Production security headers. The CSP allows only this site's own scripts, styles, images and API calls, plus
 * Cashfree's checkout for online fee payment.
 * Next.js needs inline scripts and styles for hydration and next/font; dev mode also needs eval for fast refresh,
 * so the CSP is applied to production builds only.
 */
// Cashfree's checkout (online fee payment): its script, its API, and the payment pages it opens or posts to,
// as listed in the @cashfreepayments/cashfree-js README.
const CASHFREE_API = "https://api.cashfree.com https://sandbox.cashfree.com";
const CASHFREE_PAGES = "https://sdk.cashfree.com https://payments.cashfree.com https://payments-test.cashfree.com";

const contentSecurityPolicy = [
  "default-src 'self'",
  "script-src 'self' 'unsafe-inline' https://sdk.cashfree.com",
  "style-src 'self' 'unsafe-inline'",
  "img-src 'self' data: blob:",
  "font-src 'self'",
  `connect-src 'self' ${CASHFREE_API}`,
  `frame-src ${CASHFREE_PAGES} ${CASHFREE_API}`,
  "frame-ancestors 'none'",
  "base-uri 'self'",
  `form-action 'self' ${CASHFREE_PAGES} ${CASHFREE_API}`,
  "object-src 'none'",
].join("; ");

const securityHeaders = [
  { key: "X-Frame-Options", value: "DENY" },
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
  { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=(), payment=()" },
  ...(isProd
    ? [
        { key: "Content-Security-Policy", value: contentSecurityPolicy },
        { key: "Strict-Transport-Security", value: "max-age=31536000; includeSubDomains" },
      ]
    : []),
];

const nextConfig: NextConfig = {
  reactStrictMode: true,
  poweredByHeader: false,
  // The floating Next.js dev-tools badge looks like part of the app in demos; keep it off.
  devIndicators: false,
  // A self-contained server bundle for the production Docker image.
  output: "standalone",
  async headers() {
    return [{ source: "/:path*", headers: securityHeaders }];
  },
};

export default nextConfig;
