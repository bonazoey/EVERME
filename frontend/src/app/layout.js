import "./globals.css";
import {
  Inter,
  Libre_Caslon_Text,
  Noto_Sans_KR,
  Noto_Serif_KR,
} from "next/font/google";
import AuthContextProvider from "./context/AuthContext";

// 본문 Inter·Noto Sans KR, 제목 Libre Caslon Text·Noto Serif KR. 색·글꼴 토큰은 globals.css에서 쓴다.
const sans = Inter({ subsets: ["latin"], weight: ["400", "600"], variable: "--font-body", display: "swap" });
const sansKr = Noto_Sans_KR({ weight: ["400", "600", "700"], variable: "--font-body-kr", display: "swap", preload: false });
const serif = Libre_Caslon_Text({ subsets: ["latin"], weight: ["400", "700"], variable: "--font-heading", display: "swap" });
const serifKr = Noto_Serif_KR({ weight: ["600"], variable: "--font-heading-kr", display: "swap", preload: false });

export const metadata = {
  title: "EVERME · 나를 이어가는 대화",
  description: "일상의 대화로 나를 기록하고, 나의 이야기를 이어갑니다.",
  icons: {
    icon: { url: "/everme_logo.svg", type: "image/svg+xml", sizes: "any" },
  },
};
export default function RootLayout({ children }) {
  return (
    <html lang="ko" className={`${sans.variable} ${sansKr.variable} ${serif.variable} ${serifKr.variable}`}>
      <body>
        <AuthContextProvider>
          {children}
        </AuthContextProvider>
      </body>
    </html>
  );
}
