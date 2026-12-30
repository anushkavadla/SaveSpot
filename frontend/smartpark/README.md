# SAVESPOT Frontend (`frontend/smartpark`)

Active React + Vite + Three.js web application for the SAVESPOT Smart Parking & Vehicle Management Platform.

## Prerequisites

- **Node.js 20+** and **npm**
- Running SAVESPOT Spring Boot backend (local `http://localhost:4040` or a deployed backend URL)

## Local Setup

1. Install dependencies cleanly:
   ```bash
   npm ci
   ```
2. Configure environment variables if needed (see [`.env.example`](./.env.example)):
   - In local development (`npm run dev`), missing `VITE_API_URL` falls back to `http://localhost:4040`.
   - For production builds (`npm run build`), `VITE_API_URL` is **required**—set it to your actual backend URL (for example via `.env.production` or Vercel Environment Variables).
3. Start the development server (`http://localhost:5173`):
   ```bash
   npm run dev
   ```

## Scripts & Verification

```bash
# Lint source files (Oxlint)
npm run lint

# Run frontend unit tests (Node built-in test runner)
node --test test-frontend-p0a.test.js test-parking-timer.test.js

# Build production bundle into dist/
npm run build

# Preview production build locally
npm run preview
```

## Notes

- Client-side SPA routes (`/`, `/login`, `/signup`, `/parking`, `/active`, `/checkout/:sessionId`, `/vehicles`, `/history`, `/profile`) are supported in production via [`vercel.json`](./vercel.json).
- Checkout payment selection (`UPI`, `CARD`, `CASH`) triggers backend billing simulation (`PAY-*` reference generation) and does not integrate a real payment gateway.
