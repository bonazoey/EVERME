import api from "./axios";

export function startGoogleLogin() {
    // OAuth starts at the backend, which redirects the browser to Google.
    // eslint-disable-next-line @next/next/no-location-assign-relative-destination
    window.location.href = `${api.defaults.baseURL}/member/oauth/google`;
}

export function googleOAuthResult() {
    return api.post("/member/oauth/google/result", {}, { withCredentials: true });
}

export function googleSignupInfo() {
    return api.get("/member/oauth/google/signup", { withCredentials: true });
}

export function googleSignup(profile) {
    return api.post("/member/oauth/google/signup", profile, { withCredentials: true });
}

export function requestAccountRecovery(email) {
    return api.post("/member/recovery/request", { email });
}

export function recoverAccount(token) {
    return api.post("/member/recovery", { token });
}

export function requestPasswordReset(email) {
    return api.post("/member/password/request", { email });
}
export function resetPassword(token, newPassword){
    return api.post("/member/password", { token, newPassword });
} 

export function requestEmailVerification(email){
    return api.post("/member/email", { email });
}
export function confirmEmailVerification(email, code){
    return api.post("/member/email/confirm", { email, code });
}

export function memberSignUp(signupForm){
    return api.post("/member/signup", signupForm);
}

export function updateMemberProfile(profile) {
    return api.patch("/member", profile);
}

export function uploadMemberProfileImage(file) {
    const form = new FormData();
    form.append("file", file);
    return api.post("/member/image", form);
}

export function getMemberProfileImage() {
    return api.get("/member/image", { responseType: "blob" });
}

export function withdrawMember() {
    return api.delete("/member");
}

export function memberLogin(loginForm){
    return api.post("/member/login", loginForm);
}

export const confirmMemberLogin = (challenge, code) => api.post("/member/login/confirm", { challenge, code });
export const getLoginSessions = () => api.get("/member/sessions");
export const revokeLoginSession = (id) => api.delete(`/member/sessions/${encodeURIComponent(id)}`);
export const revokeAllLoginSessions = () => api.delete("/member/sessions");
export const revokeCurrentLoginSession = (token) => api.delete("/member/sessions/current",
    { headers: { Authorization: `Bearer ${token}` } });
export const getTwoFactor = () => api.get("/member/two-factor");
export const updateTwoFactor = (enabled) => api.patch("/member/two-factor", { enabled });

export const getGoogleConnection = () => api.get("/member/oauth/google/connection");
export const startGoogleConnection = () => api.post("/member/oauth/google/connection/start", {}, { withCredentials: true });
export const disconnectGoogle = (password) => api.post("/member/oauth/google/connection/delete", { password });

export const getConversationSettings = () => api.get("/member/settings");
export const getMyDataExport = () => api.get("/member/export", { responseType: "blob", timeout: 120000 });
export const updateConversationSettings = (settings) => api.patch("/member/settings", settings);

export function getMyMember(jwt) {
 return api.get("/member", { headers: { Authorization: `Bearer ${jwt}` } });
}
