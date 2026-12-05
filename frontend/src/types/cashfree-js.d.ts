// The parts of @cashfreepayments/cashfree-js the app uses (the package ships no types).
declare module "@cashfreepayments/cashfree-js" {
  export interface CashfreeCheckoutResult {
    error?: { message?: string };
    redirect?: boolean;
  }
  export interface Cashfree {
    checkout(options: { paymentSessionId: string; redirectTarget?: "_self" | "_blank" | "_top" | "_modal" }): Promise<CashfreeCheckoutResult>;
  }
  export function load(options: { mode: "sandbox" | "production" }): Promise<Cashfree | null>;
}
