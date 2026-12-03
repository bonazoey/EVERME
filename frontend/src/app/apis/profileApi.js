import api from "./axios";

export function getMyDomainElementScores(jwt, domain, signal) {
  return api.get(`/api/analysis/${encodeURIComponent(domain)}/elements`, {
    headers: { Authorization: `Bearer ${jwt}` }, signal,
  });
}

export function refreshMyAnalysis(jwt) {
  return api.post("/api/analysis/refresh", null, {
    headers: { Authorization: `Bearer ${jwt}` },
    timeout: 600000,
  });
}

export function getMyCloneDashboard(jwt, signal) {
  return api.get("/api/clone", {
    headers: { Authorization: `Bearer ${jwt}` },
    signal,
  });
}
