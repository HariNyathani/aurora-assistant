import type { Locale, Page } from "./content";

const copy = {
    en: {
        intro: "A self-hosted AI assistant for Android. Start on your phone or tablet, choose a model on your Runner, and keep your conversation history on the Hub you operate.",
        guide: "Source and setup",
        upstream: "Upstream HAPI",
        unavailable: "This page could not be found.",
        home: "Aurora home",
    },
    zh: {
        intro: "一款自托管的 Android AI 助手。在手机或平板上开启对话，选择运行器上的模型，并将对话历史保存在您自己运营的 Hub 上。",
        guide: "源代码与配置",
        upstream: "上游项目 HAPI",
        unavailable: "找不到此页面。",
        home: "Aurora 首页",
    },
} as const;

export function App({ locale, page }: { locale: Locale; page: Page }) {
    const text = copy[locale];
    return (
        <main className="mx-auto flex min-h-dvh w-full max-w-3xl flex-col justify-center px-6 py-20">
            <img src="/icon.svg" width="80" height="80" alt="" />
            <h1 className="mt-6 text-6xl font-semibold tracking-tight">Aurora</h1>
            {page === "home" ? (
                <>
                    <p className="mt-5 text-2xl">Your AI. Your models. Your infrastructure.</p>
                    <p className="mt-5 max-w-xl text-lg">{text.intro}</p>
                    <nav className="mt-8 flex flex-wrap gap-6">
                        <a className="underline" href="/docs/aurora/setup.html">{text.guide}</a>
                        <a className="underline" href="https://github.com/tiann/hapi">{text.upstream}</a>
                        <a className="underline" href={locale === "en" ? "/zh/" : "/"} hrefLang={locale === "en" ? "zh-Hans" : "en"}>
                            {locale === "en" ? "简体中文" : "English"}
                        </a>
                    </nav>
                </>
            ) : (
                <>
                    <p className="mt-5 text-2xl">{text.unavailable}</p>
                    <a className="mt-8 underline" href={locale === "en" ? "/" : "/zh/"}>{text.home}</a>
                </>
            )}
        </main>
    );
}
