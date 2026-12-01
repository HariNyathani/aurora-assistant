export const LOCALES = ["en", "zh"] as const;
export type Locale = typeof LOCALES[number];
export type Page = "home" | "notFound";
export const LANG_TAG: Record<Locale, string> = { en: "en", zh: "zh-Hans" };
export const LOCALE_PATH: Record<Locale, string> = { en: "/", zh: "/zh/" };
