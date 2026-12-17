# Backstop AOA Screencast download site

Static page plus an R2 bucket that serves the three computer receiver packages and the APK.

- Site id: `b7d41c62-3f8a-4e51-9a2d-6c05e1f8b3a7`
- Production: https://pixelcast-downloads-h7h0jt.freebuff.site
- Preview: https://pixelcast-downloads-h7h0jt-preview.freebuff.site

(The host name keeps the old `pixelcast-downloads` prefix because the site
deployment was created before the rename. The page content uses the new name.)

## Files

| Path | Served from | Size |
| --- | --- | --- |
| `/` | `public/index.html` | ~6 KB |
| `/download/Backstop-AOA-Screencast-1.2.0.apk` | R2 key of the same name | 846 KB |
| `/download/Backstop-AOA-Screencast-1.2.0-windows-x64.zip` | R2 key of the same name | 37 MB |
| `/download/Backstop-AOA-Screencast-1.2.0-linux-x64-offline.tar.gz` | R2 key of the same name | 31 MB |
| `/download/backstop-aoa-screencast_1.2.0_amd64.deb` | R2 key of the same name | 24 MB |

The Worker streams R2 objects with `Content-Disposition: attachment` and Range
support, so a stopped download can continue. The repository contains no APK or
other binary: the release files live in the bucket only.

The version in the APK file name stops a browser from serving a cached APK from
an older release, because Android would install that old version again.

## Deploy

```bash
# from the workspace root
# deploy site/manifest.json to the preview and production environments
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
