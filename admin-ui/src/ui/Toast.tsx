import { createContext, useCallback, useContext, useState, type ReactNode } from "react";
import { Toast as RadixToast } from "radix-ui";
import { cx } from "./cx";

type Item = { id: number; text: string; tone: "neutral" | "danger" };
type ToastApi = { show: (text: string, tone?: Item["tone"]) => void };

const ToastContext = createContext<ToastApi>({ show: () => {} });

export function useToast(): ToastApi {
  return useContext(ToastContext);
}

/** Short confirmations ("Saved", "Copied") in the bottom right corner. */
export function ToastProvider({ children }: { children: ReactNode }) {
  const [items, setItems] = useState<Item[]>([]);
  const show = useCallback((text: string, tone: Item["tone"] = "neutral") => {
    setItems((xs) => [...xs, { id: Date.now() + Math.random(), text, tone }]);
  }, []);
  return (
    <ToastContext.Provider value={{ show }}>
      <RadixToast.Provider duration={3000}>
        {children}
        {items.map((t) => (
          <RadixToast.Root
            key={t.id}
            data-testid="toast"
            onOpenChange={(open) => !open && setItems((xs) => xs.filter((x) => x.id !== t.id))}
            className={cx(
              "rounded-md border px-3 py-2 text-sm shadow-md",
              t.tone === "danger" ? "border-danger/40 bg-surface text-danger" : "border-line bg-surface text-ink",
            )}
          >
            <RadixToast.Title>{t.text}</RadixToast.Title>
          </RadixToast.Root>
        ))}
        <RadixToast.Viewport className="fixed bottom-4 right-4 z-50 flex w-80 flex-col gap-2 outline-none" />
      </RadixToast.Provider>
    </ToastContext.Provider>
  );
}
