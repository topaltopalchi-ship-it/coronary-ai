export interface Env {
  AI: Ai;
  APP_ACCESS_TOKEN: string;
}

const MODEL = "@cf/meta/llama-3.2-11b-vision-instruct";
const MAX_IMAGE_DATA_URL_LENGTH = 5_500_000;
const ALLOWED_IMAGE_PREFIXES = [
  "data:image/jpeg;base64,",
  "data:image/png;base64,",
  "data:image/webp;base64,",
];

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
    },
  });
}

function isAuthorized(request: Request, env: Env): boolean {
  const configured = env.APP_ACCESS_TOKEN?.trim();
  if (!configured) return false;
  const supplied = request.headers.get("authorization") ?? "";
  return supplied === `Bearer ${configured}`;
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);

    if (request.method === "GET" && url.pathname === "/health") {
      return json({ ok: true, provider: "cloudflare-workers-ai", model: MODEL });
    }

    // One-time Meta license acceptance for the hosted Llama model.
    if (request.method === "POST" && url.pathname === "/v1/accept-terms") {
      if (!isAuthorized(request, env)) {
        return json({ error: "unauthorized_or_worker_secret_missing" }, 401);
      }
      try {
        const result = await env.AI.run(MODEL, { prompt: "agree" });
        return json({ ok: true, licenseAcceptanceRequest: "sent", result });
      } catch {
        return json({ error: "license_acceptance_request_failed" }, 503);
      }
    }

    if (request.method !== "POST" || url.pathname !== "/v1/vision") {
      return json({ error: "not_found" }, 404);
    }

    if (!isAuthorized(request, env)) {
      return json({ error: "unauthorized_or_worker_secret_missing" }, 401);
    }

    const contentLength = Number(request.headers.get("content-length") ?? "0");
    if (contentLength > 6_000_000) {
      return json({ error: "request_too_large", maxBytes: 6_000_000 }, 413);
    }

    let payload: { image?: unknown };
    try {
      const rawBody = await request.text();
      if (rawBody.length > 6_000_000) {
        return json({ error: "request_too_large", maxBytes: 6_000_000 }, 413);
      }
      payload = JSON.parse(rawBody) as { image?: unknown };
    } catch {
      return json({ error: "invalid_json" }, 400);
    }

    if (typeof payload.image !== "string" ||
        payload.image.length > MAX_IMAGE_DATA_URL_LENGTH ||
        !ALLOWED_IMAGE_PREFIXES.some(prefix => payload.image!.startsWith(prefix))) {
      return json({
        error: "invalid_image",
        detail: "Provide a JPEG, PNG, or WebP data URL within the size limit.",
      }, 400);
    }

    try {
      const imageDataUrl = payload.image;
      const imageBase64 = imageDataUrl.substring(imageDataUrl.indexOf(",") + 1);
      const result = await env.AI.run(MODEL, {
        messages: [
          {
            role: "system",
            content:
              "You are a general-purpose image description model, not a medical diagnostic system. " +
              "Do not diagnose disease, identify stenosis, estimate percentages, measure lesion length, " +
              "recommend stents or treatment, calculate SYNTAX, or claim to detect dissection, perforation, " +
              "or myocardial bridging. For a coronary angiography image, provide only a cautious description " +
              "of visible image quality and broad visual structures if clearly recognizable. If uncertain, say so. " +
              "Never infer missing views, scale, calibration, or clinical context. State that expert review is required.",
          },
          {
            role: "user",
            content:
              "Describe only what is visually apparent in this image. Return concise JSON-like sections: " +
              "image_quality, broad_visible_structures, uncertainty, and limitations. " +
              "If it is not clearly an angiography image, say that.",
          },
        ],
        // Workers AI expects the base64 bytes, not the data-URL prefix.
        image: imageBase64,
        max_tokens: 500,
        temperature: 0.1,
      });

      return json({
        ok: true,
        provider: "cloudflare-workers-ai",
        model: MODEL,
        researchOnly: true,
        result,
      });
    } catch {
      // Do not return provider internals or log the image/prompt.
      return json({ error: "inference_failed_or_free_quota_unavailable" }, 503);
    }
  },
} satisfies ExportedHandler<Env>;
