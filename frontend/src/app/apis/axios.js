import axios from "axios";

const api = axios.create({
  baseURL: "/backend", // Next.js를 통해 백엔드로 요청한다.
  timeout: 30000, // 요청을 보낸 뒤 응답을 기다리는 제한 시간
  withCredentials: true,
});

export default api;
