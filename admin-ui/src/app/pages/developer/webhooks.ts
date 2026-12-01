/** Pure helpers of the Webhooks pages (dashboard spec §12.2). */

export const DELIVERY_STATES = [
  { value: "canceled", label: "Canceled" },
  { value: "delivered", label: "Delivered" },
  { value: "failed", label: "Failed" },
  { value: "in_progress", label: "In Progress" },
  { value: "scheduled", label: "Scheduled" },
];

const HTTP_TEXT: Record<number, string> = {
  200: "OK", 201: "Created", 202: "Accepted", 204: "No Content", 301: "Moved Permanently", 302: "Found",
  400: "Bad Request", 401: "Unauthorized", 403: "Forbidden", 404: "Not Found", 405: "Method Not Allowed",
  408: "Request Timeout", 409: "Conflict", 410: "Gone", 422: "Unprocessable Content", 429: "Too Many Requests",
  500: "Internal Server Error", 502: "Bad Gateway", 503: "Service Unavailable", 504: "Gateway Timeout",
};

export function stateLabel(state: string): string {
  return DELIVERY_STATES.find((s) => s.value === state)?.label ?? state;
}

export function stateTone(state: string): "success" | "danger" | "neutral" | "warning" {
  return state === "delivered" ? "success" : state === "failed" ? "danger" : state === "canceled" ? "neutral" : "warning";
}

/** "HTTP 405 Method Not Allowed", as WorkOS's delivery pane shows it. */
export function httpStatus(code: number): string {
  const text = HTTP_TEXT[code];
  return text ? `HTTP ${code} ${text}` : `HTTP ${code}`;
}

/** Checks or unchecks a set of event names (one event, or a whole group of the tree). */
export function toggleEvents(selected: string[], names: string[], on: boolean): string[] {
  return on ? [...new Set([...selected, ...names])] : selected.filter((s) => !names.includes(s));
}

export function countEvents(n: number): string {
  return `${n} ${n === 1 ? "Event" : "Events"}`;
}
