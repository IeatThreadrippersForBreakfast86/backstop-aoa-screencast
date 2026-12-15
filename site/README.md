# PixelCast download site

Static page plus an R2 bucket that serves the two large packages.

- Site id: `b7d41c62-3f8a-4e51-9a2d-6c05e1f8b3a7`
- Production: https://pixelcast-downloads-h7h0jt.freebuff.site
- Preview: https://pixelcast-downloads-h7h0jt-preview.freebuff.site

## Files

| Path | Served from | Size |
| --- | --- | --- |
| `/` | `public/index.html` | 5 KB |
| `/PixelCast-debug.apk` | `public/PixelCast-debug.apk` (static asset) | 882 KB |
| `/download/PixelCast-1.1.1-linux-x64-offline.tar.gz` | R2 key of the same name | 67 MB |
| `/download/pixelcast_1.1.1_amd64.deb` | R2 key of the same name | 55 MB |

The Worker streams R2 objects with `Content-Disposition: attachment` and Range
support, so a stopped download can continue.

Copy `dist/PixelCast-debug.apk` into `public/` before a deploy. The APK is the only
binary in this folder.

## Deploy

```bash
# from the workspace root
npx wrangler dev --config ...        # optional local check
# then deploy site/manifest.json to the preview environment
```

The manifest `site/manifest.json` lists `worker.js` and the `public` folder.
Paths inside it are relative to the manifest.

## Replace a package

The Worker has no upload route, so an outside request cannot change the files.
To publish a new build:

1. Add a temporary POST branch to `worker.js` that writes
   `env.FILES.put(name, request.body)` for a random, unlisted path.
2. Deploy, `curl --data-binary @<file>` to that path for both environments.
3. Remove the branch and deploy again.

The checksums on the page (`public/index.html`) must be updated in the same
commit.
