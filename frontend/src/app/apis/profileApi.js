import api from "./axios";

export function getMyProfileDomain(jwt, domain, signal) {
  return api.get(`/api/profile/domains/${encodeURIComponent(domain)}`, {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}

export function refreshMyAnalysis(jwt) {
  return api.post("/api/me/analysis/refresh", null, {
    headers: { Authorization: `Bearer ${jwt}` },
    timeout: 300000,
  });
}

export function getMyAnalysisProfile(jwt, signal) {
  return api.get("/api/profile/getDashboard", {
    headers: { Authorization: `Bearer ${jwt}` },
    signal,
  });
}
