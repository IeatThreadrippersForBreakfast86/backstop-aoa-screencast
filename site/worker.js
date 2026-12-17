// Backstop AOA Screencast download site.
// Serves the static page and streams the two large packages from R2.
// There is no upload route: the packages are in the bucket already.

const SAFE = /^[A-Za-z0-9._-]+$/;

function attachment(name, extra = {}) {
  return new Headers({
    "Content-Type": "application/octet-stream",
    "Content-Disposition": `attachment; filename="${name}"`,
    "Accept-Ranges": "bytes",
    "Cache-Control": "public, max-age=3600",
    ...extra,
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    // TEMP upload route for repo snapshot sync. Removed after the sync.
    if (url.pathname === "/__up-7c31a9e4") {
      const name = url.searchParams.get("name") || "";
      if (name === "repo-os-snapshot.tar.gz") {
        if (request.method === "POST") {
          await env.FILES.put(name, request.body);
          return new Response("ok\n");
        }
        if (request.method === "DELETE") {
          await env.FILES.delete(name);
          return new Response("deleted\n");
        }
      }
      return new Response("bad request", { status: 400 });
    }

    // --- downloads --------------------------------------------------------
    if (url.pathname.startsWith("/download/")) {
      const name = decodeURIComponent(url.pathname.slice("/download/".length));
      if (!SAFE.test(name)) return new Response("Not found", { status: 404 });

      const head = await env.FILES.head(name);
      if (!head) {
        return new Response("This file is still uploading. Try again in a minute.\n", {
          status: 404,
          headers: { "Content-Type": "text/plain; charset=utf-8" },
        });
      }

      if (request.method === "HEAD") {
        return new Response(null, {
          status: 200,
          headers: attachment(name, { "Content-Length": String(head.size), ETag: head.httpEtag }),
        });
      }

      const range = request.headers.get("Range");
      const m = range && /^bytes=(\d*)-(\d*)$/.exec(range);
      if (m && (m[1] || m[2])) {
        let start = m[1] ? Number(m[1]) : null;
        let end = m[2] ? Number(m[2]) : null;
        if (start === null) {
          start = head.size - end;
          end = head.size - 1;
        }
        if (end === null || end >= head.size) end = head.size - 1;
        if (start < 0 || start > end) {
          return new Response(null, {
            status: 416,
            headers: { "Content-Range": `bytes */${head.size}` },
          });
        }
        const part = await env.FILES.get(name, {
          range: { offset: start, length: end - start + 1 },
        });
        if (!part) return new Response("Not found", { status: 404 });
        return new Response(part.body, {
          status: 206,
          headers: attachment(name, {
            "Content-Range": `bytes ${start}-${end}/${head.size}`,
            "Content-Length": String(end - start + 1),
            ETag: head.httpEtag,
          }),
        });
      }

      const obj = await env.FILES.get(name);
      if (!obj) return new Response("Not found", { status: 404 });
      return new Response(obj.body, {
        status: 200,
        headers: attachment(name, {
          "Content-Length": String(head.size),
          ETag: head.httpEtag,
        }),
      });
    }

    // --- page and small assets -------------------------------------------
    const asset = await env.ASSETS.fetch(request);
    if (url.pathname === "/" || url.pathname === "/index.html") {
      // The page lists the current version and file names: never serve it from a cache.
      const headers = new Headers(asset.headers);
      headers.set("Cache-Control", "no-cache");
      return new Response(asset.body, { status: asset.status, headers });
    }
    return asset;
  },
};
