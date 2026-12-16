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
              "You are assisting with a RESEARCH-ONLY visual description of medical images. " +
              "You are not a cardiologist and must not make a diagnosis or treatment recommendation. " +
              "When the image appears to be coronary angiography, describe only directly visible, " +
              "contrast-filled coronary vessel paths. You may mention Left Main (LM), LAD, or LCX " +
              "only when the anatomy is visually clear; otherwise label the vessel identity as uncertain. " +
              "Do not invent branches, lesions, stenosis, occlusions, collateral flow, dissection, " +
              "perforation, myocardial bridging, measurements, or clinical context. " +
              "Do not describe vessels as tumor or other tissue merely because the image is unclear. " +
              "Never estimate stenosis percentage, lesion length, vessel diameter, stent size, or SYNTAX score. " +
              "Assess image quality separately from anatomy. Explicitly state uncertainty wherever present; " +
              "never claim there is no uncertainty unless the claim is genuinely justified. " +
              "If the image is too poor or the view is insufficient, say that the anatomy cannot be assessed. " +
              "Do not infer information from other angiographic views or video frames that were not provided. " +
              "Always state that specialist review is required and that this output is not for clinical decisions. " +
              "Respond in Persian (Farsi), using concise, clearly labeled sections.",
          },
          {
            role: "user",
            content:
              "بررسی پژوهشی و صرفاً توصیفی تصویر: " +
              "۱) آیا تصویر به‌وضوح آنژیوگرافی کرونر است؟ " +
              "۲) کیفیت تصویر و محدودیت‌های دید چیست؟ " +
              "۳) فقط مسیر عروق کنتراست‌گرفته‌ای را که واقعاً قابل مشاهده است توصیف کن. " +
              "۴) اگر تشخیص LM، LAD یا LCX قطعی نیست، صریحاً نامشخص بنویس. " +
              "۵) عدم‌قطعیت‌ها را ذکر کن. " +
              "از تشخیص بیماری، تعیین تنگی یا پیشنهاد درمان خودداری کن.",
          },
        ],
        // Workers AI expects the base64 bytes, not the data-URL prefix.
        image: imageBase64,
        max_tokens: 600,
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
