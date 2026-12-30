# SAVESPOT — Smart Parking & Vehicle Management Platform

SAVESPOT is a full-stack smart parking and vehicle management platform built with **React + Vite + Three.js** and **Java 17 + Spring Boot + MySQL/TiDB**. Users can register vehicles, explore multi-level 3D parking availability (`P1`–`P3`), allocate size-compatible bays, track active parking sessions with live billing estimates, complete simulated checkout payments, and review parking history.

> **Repository note:** The active frontend application lives in [`frontend/smartpark/`](./frontend/smartpark/). (`frontend/smartpark-ui/` is an earlier starter/prototype kept separately in the repository.)

---

## Key Features

- **JWT Authentication & Role-Based Access**
  - User signup (`POST /api/auth/signup`), login (`POST /api/auth/login`), and profile restoration (`GET /api/users/me`).
  - Stateless HMAC-SHA JWT tokens, BCrypt password hashing, IP-based auth rate limiting, and `USER` / `ADMIN` role guards.
  - Automatic stale-token cleanup and logout on `401 Unauthorized` responses.
- **Vehicle Management**
  - Register, update, list, and delete vehicles (`TWO_WHEELER`, `CAR`, `HEAVY_VEHICLE`).
  - Strict slot-size compatibility enforcement (`SMALL`, `MEDIUM`, `LARGE`).
  - Data-integrity guards preventing `vehicleType` edits during an `ACTIVE` parking session and preventing deletion when historical sessions or reservations exist.
- **Interactive 3D Parking Visualization**
  - Three.js / React Three Fiber 3D layout (`P1`, `P2`, `P3`, 40 bays each / 120 seeded bays total) showing live bay states (`AVAILABLE`, `OCCUPIED`, `RESERVED`, `OUT_OF_SERVICE`), selected bays, and the user's active bay.
  - Automatic level filtering and compatible bay discovery (`GET /api/parking-slots/find`).
- **Concurrency-Safe Slot Allocation & Admin Controls**
  - Pessimistic row locking (`PESSIMISTIC_WRITE`) with consistent lock ordering (`Vehicle -> ParkingLot -> ParkingSlot -> ParkingSession/Reservation`) to prevent double-booking and availability counter drift under concurrent load.
  - Admin controls to add slots, generate slots, and update bay status—blocking overrides on `OCCUPIED` bays or `RESERVED` bays holding live `CONFIRMED` reservations.
- **Reservations (Backend REST API & Client Service)**
  - Backend API endpoints (`POST /api/reservations`, `GET /api/reservations`, `POST /api/reservations/{id}/cancel`) and `reservationService` in [`frontend/smartpark/src/api/services.js`](./frontend/smartpark/src/api/services.js) support creating holds, lazy expiration (`CONFIRMED -> EXPIRED`), cancellation, and check-in into a `RESERVED` bay without double-decrementing availability. *(The current web UI flows focus on direct bay selection, check-in, and checkout.)*
- **Check-In, Simulated Checkout & Parking History**
  - Single active session enforcement per vehicle, live elapsed timer, and authoritative server-side hourly ceiling billing (minimum 1 hour: ₹10/hr `TWO_WHEELER`, ₹20/hr `CAR`, ₹40/hr `HEAVY_VEHICLE`).
  - **Simulated Payment Notice:** Checkout (`UPI`, `CARD`, or `CASH`) generates a `PAY-*` payment reference and timestamp for academic/portfolio demonstration only. **No external payment gateway is connected**, and card numbers/CVVs are never collected or stored.

---

## Technology Stack

### Frontend (`frontend/smartpark`)
- React 19 & Vite 8
- React Router DOM 7
- Three.js & React Three Fiber (`@react-three/fiber`, `@react-three/drei`)
- ESLint/Oxlint (`oxlint`) & Node.js built-in test runner (`node --test`)

### Backend (`backend`)
- Java 17 & Spring Boot 4.1.1 (Spring WebMVC, Spring Data JPA / Hibernate, Spring Security, Bean Validation)
- JJWT 0.12.6 (stateless JWT auth)
- Lombok
- MySQL Connector/J (`mysql-connector-j`) — compatible with MySQL 8 and TiDB Cloud Starter
- H2 Database (MySQL compatibility mode for isolated integration tests)

---

## System Architecture

```text
+-----------------------+          HTTPS / REST (JSON + Bearer JWT)          +-----------------------------+
|  React + Vite SPA     |  ----------------------------------------------->  |  Spring Boot API            |
|  (frontend/smartpark) |                                                    |  (backend, Java 17)         |
|  - Vercel Hosting     |  <-----------------------------------------------  |  - Render (Docker)          |
+-----------------------+                                                    +--------------+--------------+
                                                                                            |
                                                                                            | JDBC / TLS
                                                                                            v
                                                                             +--------------+--------------+
                                                                             |  MySQL / TiDB Cloud Starter |
                                                                             |  (smart_parking database)   |
                                                                             +-----------------------------+
```

---

## Local Development Setup

### Prerequisites
- **Java 17+**
- **Node.js 20+** and **npm**
- **MySQL 8+** (or a **TiDB Cloud Starter** cluster) for running the backend server locally *(Maven tests use in-memory H2 and do not require an external database)*

### 1. Backend (`backend/`)

1. Navigate to the backend directory and review [`backend/.env.example`](./backend/.env.example):
   ```bash
   cd backend
   ```
2. Ensure your MySQL database exists (for local MySQL: `CREATE DATABASE smart_parking;`).
3. Set the required environment variables (no hardcoded credentials exist in the repo):

   **PowerShell (Windows):**
   ```powershell
   $env:SPRING_DATASOURCE_URL="jdbc:mysql://localhost:3306/smart_parking"
   $env:SPRING_DATASOURCE_USERNAME="root"
   $env:SPRING_DATASOURCE_PASSWORD="<your-mysql-password>"
   $env:JWT_SECRET="<at-least-32-character-random-secret>"
   ```

   **Bash (macOS/Linux):**
   ```bash
   export SPRING_DATASOURCE_URL="jdbc:mysql://localhost:3306/smart_parking"
   export SPRING_DATASOURCE_USERNAME="root"
   export SPRING_DATASOURCE_PASSWORD="<your-mysql-password>"
   export JWT_SECRET="<at-least-32-character-random-secret>"
   ```
4. Start the Spring Boot server (defaults to port `4040`):
   ```bash
   ./mvnw spring-boot:run
   # On Windows: .\mvnw.cmd spring-boot:run
   ```

### 2. Frontend (`frontend/smartpark/`)

1. Navigate to the active frontend folder and install dependencies:
   ```bash
   cd frontend/smartpark
   npm ci
   ```
2. Optionally copy [`frontend/smartpark/.env.example`](./frontend/smartpark/.env.example) to `.env.local` (by default, dev mode uses `http://localhost:4040`):
   ```bash
   VITE_API_URL=http://localhost:4040
   ```
3. Start the Vite development server (`http://localhost:5173`):
   ```bash
   npm run dev
   ```

---

## Environment Variables

### Backend

| Variable | Required | Default / Notes |
|---|---|---|
| `SPRING_DATASOURCE_URL` | Yes (cloud) | `jdbc:mysql://<host>:<port>/<db>` (or `mysql://...`; `DatasourceEnvironmentPostProcessor` normalizes URIs and adds TLS params for `*.tidbcloud.com`). Local fallback: `jdbc:mysql://localhost:3306/smart_parking`. Also recognizes `MYSQL_URL` / `DATABASE_URL`. |
| `SPRING_DATASOURCE_USERNAME` | Yes | Local fallback: `root` (for TiDB Cloud Starter, use your full prefixed cluster username verbatim). |
| `SPRING_DATASOURCE_PASSWORD` | Yes | Empty by default; must be provided via environment. |
| `JWT_SECRET` | Yes | No default (app fails fast if missing). Use a strong random secret (>= 32 bytes for HS256). |
| `JWT_EXPIRATION_MS` | No | `86400000` (24 hours). |
| `PORT` | No | `4040`. |
| `CORS_ALLOWED_ORIGINS` | No | Comma-separated extra allowed origins appended to `SecurityConfig` defaults (`http://localhost:5173`, `http://127.0.0.1:5173`, and deployed URLs). |

### Frontend (`frontend/smartpark`)

| Variable | Required | Notes |
|---|---|---|
| `VITE_API_URL` | Yes in prod | Public backend base URL (e.g., `https://your-backend.onrender.com`). Trailing slashes are stripped. **Production builds fail fast with a clear configuration error rather than falling back to localhost.** Never put secrets in `VITE_*` variables. |

---

## Running Tests & Verification

### Backend Tests (H2 in MySQL mode)
```bash
cd backend
./mvnw test          # Windows: .\mvnw.cmd test
```

### Frontend Lint, Tests & Production Build
```bash
cd frontend/smartpark
npm run lint
node --test test-frontend-p0a.test.js test-parking-timer.test.js
npm run build
```

---

## API Endpoint Groups

All routes except `/api/auth/**` require `Authorization: Bearer <token>`.

| Group | Endpoints | Access |
|---|---|---|
| **Auth** | `POST /api/auth/signup`, `POST /api/auth/login` | Public (rate-limited) |
| **Users** | `GET /api/users/me` (own profile), `GET /api/users` | Authenticated / `ADMIN` |
| **Vehicles** | `GET /api/vehicles`, `POST /api/vehicles`, `PUT /api/vehicles/{id}`, `DELETE /api/vehicles/{id}` | Owner (`USER` / `ADMIN`) |
| **Parking Lots** | `GET /api/parking-lots`, `POST /api/parking-lots` | Authenticated / `ADMIN` |
| **Parking Levels** | `GET /api/parking-levels`, `GET /api/parking-levels/{levelCode}`, `POST /api/parking-levels` | Authenticated / `ADMIN` |
| **Parking Slots** | `GET /api/parking-slots/lot/{lotId}`, `GET /api/parking-slots/lot/{lotId}/available`, `GET /api/parking-slots/level/{levelCode}`, `GET /api/parking-slots/availability`, `GET /api/parking-slots/find` | Authenticated |
| **Slot Admin** | `POST /api/parking-slots/{lotId}`, `POST /api/parking-slots/generate/{lotId}`, `PUT /api/parking-slots/{slotId}/status?status=...` | `ADMIN` |
| **Reservations** | `POST /api/reservations`, `GET /api/reservations`, `POST /api/reservations/{id}/cancel` | Owner / `ADMIN` |
| **Sessions & Billing** | `POST /api/parking-sessions/check-in`, `POST /api/parking-sessions/{sessionId}/check-out`, `GET /api/parking-sessions` | Owner |

---

## Deployment Architecture

- **Frontend (Vercel):**
  - Root Directory: `frontend/smartpark`
  - Framework: `Vite` | Install Command: `npm ci` | Build Command: `npm run build` | Output Directory: `dist`
  - [`frontend/smartpark/vercel.json`](./frontend/smartpark/vercel.json) rewrites all routes to `/index.html` for React Router SPA navigation.
  - Configure `VITE_API_URL` in Vercel environment variables before building.
- **Backend (Render via Docker):**
  - Root Directory: `backend` (uses [`backend/Dockerfile`](./backend/Dockerfile), two-stage Maven + Eclipse Temurin 17 JRE build).
  - Configure `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `JWT_SECRET`, and (if using another frontend domain) `CORS_ALLOWED_ORIGINS`.
- **Database (TiDB Cloud Starter):**
  - MySQL 8-compatible serverless SQL over TLS (`port 4000`).
  - `DatasourceEnvironmentPostProcessor` automatically appends `sslMode=VERIFY_IDENTITY`, `tlsVersions=TLSv1.2,TLSv1.3`, and `useInformationSchema=true` for `*.tidbcloud.com` hosts when omitted.
