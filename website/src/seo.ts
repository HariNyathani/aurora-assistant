import type { Locale, Page } from "./content";

const descriptions = {
    en: "Aurora is a self-hosted AI assistant for Android. Your AI. Your models. Your infrastructure.",
    zh: "Aurora 是一款自托管的 Android AI 助手。",
};

export function renderHead(locale: Locale, page: Page): string {
    return [
        "<title>Aurora</title>",
        `<meta name="description" content="${descriptions[locale]}" />`,
        '<meta property="og:site_name" content="Aurora" />',
        '<meta property="og:title" content="Aurora" />',
        `<meta property="og:description" content="${descriptions[locale]}" />`,
        '<meta name="robots" content="noindex" />',
        '<meta name="color-scheme" content="light dark" />',
        page === "home" ? '<link rel="alternate" hreflang="en" href="/" />\n<link rel="alternate" hreflang="zh-Hans" href="/zh/" />' : "",
    ].join("\n    ");
}
