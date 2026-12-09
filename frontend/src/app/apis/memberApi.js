import api from "./axios";

export function startGoogleLogin() {
    // OAuth starts at the backend, which redirects the browser to Google.
    // eslint-disable-next-line @next/next/no-location-assign-relative-destination
    window.location.href = `${api.defaults.baseURL}/api/member/oauth/google`;
}

export function googleOAuthResult() {
    return api.post("/api/member/oauth/google/result", {}, { withCredentials: true });
}

export function googleSignupInfo() {
    return api.get("/api/member/oauth/google/signup", { withCredentials: true });
}

export function googleSignup(profile) {
    return api.post("/api/member/oauth/google/signup", profile, { withCredentials: true });
}

export function requestAccountRecovery(email) {
    return api.post("/api/member/recovery/request", { email });
}

export function recoverAccount(token) {
    return api.post("/api/member/recovery", { token });
}

export function requestPasswordReset(email) {
    return api.post("/api/member/password/request", { email });
}
export function resetPassword(token, newPassword){
    return api.post("/api/member/password", { token, newPassword });
} 

export function requestEmailVerification(email){
    return api.post("/api/member/email", { email });
}
export function confirmEmailVerification(email, code){
    return api.post("/api/member/email/confirm", { email, code });
}

export function memberSignUp(signupForm){
    return api.post("/api/member/signup", signupForm);
}

export function updateMemberProfile(profile) {
    return api.patch("/api/member", profile);
}

export function uploadMemberProfileImage(file) {
    const form = new FormData();
    form.append("file", file);
    return api.post("/api/member/image", form);
}

export function getMemberProfileImage() {
    return api.get("/api/member/image", { responseType: "blob" });
}

export function withdrawMember() {
    return api.delete("/api/member");
}

export function memberLogin(loginForm){
    return api.post("/api/member/login", loginForm);
}

export const confirmMemberLogin = (challenge, code) => api.post("/api/member/login/confirm", { challenge, code });
export const getLoginSessions = () => api.get("/api/member/sessions");
export const revokeLoginSession = (id) => api.delete(`/api/member/sessions/${encodeURIComponent(id)}`);
export const revokeAllLoginSessions = () => api.delete("/api/member/sessions");
export const revokeCurrentLoginSession = (token) => api.delete("/api/member/sessions/current",
    { headers: { Authorization: `Bearer ${token}` } });
export const getTwoFactor = () => api.get("/api/member/two-factor");
export const updateTwoFactor = (enabled) => api.patch("/api/member/two-factor", null, { params: { enabled } });

export const getGoogleConnection = () => api.get("/api/member/oauth/google/connection");
export const startGoogleConnection = () => api.post("/api/member/oauth/google/connection", {}, { withCredentials: true });
export const disconnectGoogle = (password) => api.delete("/api/member/oauth/google/connection", { data: { password } });

export const getConversationSettings = () => api.get("/api/member/settings");
export const getMyDataExport = () => api.get("/api/member/export", { responseType: "blob", timeout: 120000 });
export const updateConversationSettings = (settings) => api.patch("/api/member/settings", null, { params: { voice: settings.voice } });

export function getMyMember(jwt) {
 return api.get("/api/member", { headers: { Authorization: `Bearer ${jwt}` } });
}
