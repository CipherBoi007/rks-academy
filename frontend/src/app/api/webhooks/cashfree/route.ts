import { BACKEND_KEY_HEADER, BACKEND_URL } from "@/lib/server/session";

/**
 * Cashfree's payment webhook. The API only answers this web app (it needs the proxy key), so the webhook comes here
 * and is passed on byte for byte: the API checks Cashfree's signature over the raw body, then asks Cashfree's API
 * about the order before recording anything. Nothing here is trusted or changed.
 */
export async function POST(req: Request) {
  const body = await req.text();
  const headers: Record<string, string> = { ...BACKEND_KEY_HEADER, "content-type": "application/json" };
  for (const name of ["x-webhook-signature", "x-webhook-timestamp", "x-webhook-version"]) {
    const value = req.headers.get(name);
    if (value) headers[name] = value;
  }
  try {
    const res = await fetch(`${BACKEND_URL}/api/v1/webhooks/cashfree`, { method: "POST", headers, body, cache: "no-store" });
    // Anything but 2xx makes Cashfree retry later; the API's background check is the second safety net.
    return new Response(null, { status: res.ok ? 200 : res.status === 401 ? 401 : 502 });
  } catch {
    return new Response(null, { status: 502 });
  }
}
