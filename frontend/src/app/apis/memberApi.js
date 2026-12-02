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
    return api.post("/api/member/account-recovery-requests", { email });
}

export function recoverAccount(token) {
    return api.post("/api/member/account-recoveries", { token });
}

export function requestPasswordReset(email) {
    return api.post("/api/member/password-reset-requests", { email });
}
export function resetPassword(token, newPassword){
    return api.post("/api/member/password-resets", { token, newPassword });
} 

export function requestEmailVerification(email){
    return api.post("/api/member/email-verifications", { email });
}
export function confirmEmailVerification(email, code){
    return api.post("/api/member/email-verifications/confirm", { email, code });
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
    return api.post("/api/member/profile-image", form);
}

export function getMemberProfileImage() {
    return api.get("/api/member/profile-image", { responseType: "blob" });
}

export function withdrawMember() {
    return api.delete("/api/member");
}

export function memberLogin(loginForm){
    return api.post("/api/member/login", loginForm);
}

export const confirmMemberLogin = (challenge, code) => api.post("/api/member/login/confirm", { challenge, code });
export const getLoginSessions = () => api.get("/api/member/login-sessions");
export const revokeLoginSession = (id) => api.delete(`/api/member/login-sessions/${encodeURIComponent(id)}`);
export const revokeAllLoginSessions = () => api.delete("/api/member/login-sessions");
export const revokeCurrentLoginSession = (token) => api.delete("/api/member/login-sessions/current",
    { headers: { Authorization: `Bearer ${token}` } });
export const getTwoFactor = () => api.get("/api/member/two-factor");
export const updateTwoFactor = (enabled) => api.patch("/api/member/two-factor", { enabled });

export const getGoogleConnection = () => api.get("/api/member/oauth/google/connection");
export const startGoogleConnection = () => api.post("/api/member/oauth/google/connection/start", {}, { withCredentials: true });
export const disconnectGoogle = (password) => api.post("/api/member/oauth/google/connection/delete", { password });

export const getConversationSettings = () => api.get("/api/member/conversation-settings");
export const getMyDataExport = () => api.get("/api/member/data-export", { responseType: "blob", timeout: 120000 });
export const updateConversationSettings = (settings) => api.patch("/api/member/conversation-settings", settings);

export function getMyMember(jwt) {
 return api.get("/api/member", { headers: { Authorization: `Bearer ${jwt}` } });
}
