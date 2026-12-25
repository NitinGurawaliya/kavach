// Stands in for packages that make no sense on Cloudflare: dotenv (settings are Worker variables
// and secrets) and google-auth-library (it reads a key file; use
// VERTEX_SERVICE_ACCOUNT_JSON or VERTEX_API_KEY instead).
export class GoogleAuth {
  constructor() {
    throw new Error('Service-account files do not work on Cloudflare: set VERTEX_SERVICE_ACCOUNT_JSON or VERTEX_API_KEY');
  }
}
