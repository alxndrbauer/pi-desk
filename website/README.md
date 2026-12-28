# Pi-Desk Product Website (GitHub Pages + Custom Domain)

This directory contains the static bilingual (`DE` + `EN`) landing page for Pi-Desk, deployed automatically via [`.github/workflows/pages.yml`](../.github/workflows/pages.yml).

## Connecting Your Custom Domain on GitHub Pages

1. **Rename `CNAME.example` to `CNAME`**:
   ```sh
   cp website/CNAME.example website/CNAME
   # Replace pidesk.example.com with your own domain (e.g. pidesk.yourdomain.com)
   ```
   Also update the `OWNER` placeholder in `website/index.html` GitHub links to your GitHub username/organization.

2. **Configure DNS at your Domain Registrar**:
   - **Subdomain (e.g. `pidesk.yourdomain.com`)**:
     Create a `CNAME` record pointing `pidesk` -> `<your-github-username>.github.io.`
   - **Apex domain (e.g. `yourdomain.com`)**:
     Create `A` records pointing `@` to GitHub Pages' IPv4 addresses:
     - `185.199.108.153`
     - `185.199.109.153`
     - `185.199.110.153`
     - `185.199.111.153`

3. **Enable GitHub Pages in Repository Settings**:
   - Go to **Settings → Pages → Build and deployment → Source** and select **GitHub Actions**.
   - Once DNS propagates, enter your custom domain under **Custom domain** and check **Enforce HTTPS**.
