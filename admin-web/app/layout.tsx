import type { Metadata, Viewport } from "next";
import { Geist, Geist_Mono } from "next/font/google";
import "./globals.css";

const geistSans = Geist({
  variable: "--font-geist-sans",
  subsets: ["latin"],
});

const geistMono = Geist_Mono({
  variable: "--font-geist-mono",
  subsets: ["latin"],
});

export const metadata: Metadata = {
  title: { default: "Zekey Admin", template: "%s · Zekey Admin" },
  description: "Zekey Smart Keyboard administration console",
  robots: { index: false, follow: false },
};

export const viewport: Viewport = {
  colorScheme: "light dark",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html
      lang="en"
      className={`${geistSans.variable} ${geistMono.variable} h-full antialiased`}
      suppressHydrationWarning
    >
      <body className="min-h-full">
        <noscript>
          <p style={{ padding: "2rem", font: "14px system-ui" }}>The Zekey admin console needs JavaScript. Enable it, or check that scripts are not blocked, and reload.</p>
        </noscript>
        <script
          dangerouslySetInnerHTML={{
            __html: `(function(){function show(m){var e=document.getElementById("boot-status");if(e&&!e.dataset.err){e.dataset.err="1";e.style.color="#cf2f47";e.textContent="Script error: "+String(m).slice(0,300)}}window.addEventListener("error",function(e){var t=e.target;show(t&&t.src?"could not load "+t.src+" (blocked by the browser, an extension or a firewall?)":e.message||"a script failed")},true);window.addEventListener("unhandledrejection",function(e){show(e.reason&&e.reason.message||e.reason)})})();`,
          }}
        />
        {children}
      </body>
    </html>
  );
}
