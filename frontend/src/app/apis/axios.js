import axios from "axios";

const api = axios.create({
  baseURL: "/backend", // Next.js를 통해 백엔드로 요청한다.
  timeout: 30000, // 요청을 보낸 뒤 응답을 기다리는 제한 시간
  withCredentials: true,
});

let refreshPromise;

// 동시 요청은 하나의 재발급을 공유한다.
export function refreshAccessToken() {
  if (!refreshPromise) {
    refreshPromise = axios.post(`${api.defaults.baseURL}/api/member/refresh`, null, {
      withCredentials: true,
      timeout: 30000,
      headers: { "X-Refresh-Token": "true" },
    }).then(({ data }) => {
      if (!localStorage.getItem("jwt")) throw new Error("로그아웃되었습니다.");
      localStorage.setItem("jwt", data.token);
      api.defaults.headers.common.Authorization = `Bearer ${data.token}`;
      window.dispatchEvent(new CustomEvent("everme:token", { detail: data.token }));
      return data.token;
    }).finally(() => { refreshPromise = null; });
  }
  return refreshPromise;
}

api.interceptors.request.use((config) => {
  if (typeof window !== "undefined" && config.headers.Authorization) {
    const token = localStorage.getItem("jwt");
    if (token) config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

api.interceptors.response.use((response) => response, async (error) => {
  const config = error.config;
  if (error.response?.status !== 401 || !config?.headers?.Authorization || config._retried) throw error;
  config._retried = true;
  config.headers.Authorization = `Bearer ${await refreshAccessToken()}`;
  return api(config);
});

// 스트리밍 fetch도 만료된 액세스 토큰을 한 번 갱신한 뒤 다시 요청한다.
export async function authenticatedFetch(url, options) {
  const headers = new Headers(options.headers);
  const token = localStorage.getItem("jwt");
  if (token) headers.set("Authorization", `Bearer ${token}`);
  const response = await fetch(url, { ...options, headers });
  if (response.status !== 401) return response;
  await response.body?.cancel();
  headers.set("Authorization", `Bearer ${await refreshAccessToken()}`);
  return fetch(url, { ...options, headers });
}

export default api;
