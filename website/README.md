# Pi-Desk Product Website

Static bilingual (`DE` and `EN`) landing page for Pi-Desk, deployed automatically via [`.github/workflows/pages.yml`](../.github/workflows/pages.yml).

## Custom Domain Setup (GitHub Pages + Cloudflare)

1. `website/CNAME` contains the target hostname (`pidesk.alxnd.dev`).
2. At your DNS provider, point the subdomain to `<username>.github.io.` via `CNAME` (keep Cloudflare proxy on DNS only until GitHub issues the TLS certificate), or point an apex domain to GitHub Pages `A` records (`185.199.108.153` through `185.199.111.153`).
3. In GitHub repository Settings under Pages, choose GitHub Actions as the source, enter the custom domain, and enable Enforce HTTPS.
