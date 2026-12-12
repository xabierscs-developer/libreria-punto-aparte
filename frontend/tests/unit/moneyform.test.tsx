import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ReactNode } from "react";
import { MoneyForm } from "../../src/components/MoneyForm";
import { ToastProvider } from "../../src/components/Toast";

function wrap(ui: ReactNode) {
  const qc = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        {ui}
      </ToastProvider>
    </QueryClientProvider>,
  );
}

const entry = {
  id: 1,
  customerId: 7,
  type: "SPEND",
  amountCents: -250,
  balanceAfterCents: 750,
  source: "UI",
  actor: "t",
  actorLogin: "t",
  createdAt: "2026-11-18T10:00:00Z",
  idempotencyKey: "k",
};
const ok = (body: unknown, status = 201) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });

afterEach(() => vi.restoreAllMocks());

describe("MoneyForm: protecciones de mostrador", () => {
  it("el doble clic envía una sola petición, con Idempotency-Key y cabecera de la app", async () => {
    const fetchMock = vi
      .spyOn(globalThis, "fetch")
      .mockImplementation(
        () => new Promise((r) => setTimeout(() => r(ok(entry)), 50)),
      );
    wrap(<MoneyForm customerId={7} op="spends" />);
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("Importe"), "2,50");
    const btn = screen.getByRole("button", { name: /Cobrar/ });
    await user.dblClick(btn);

    await waitFor(() =>
      expect(screen.getByRole("status")).toHaveTextContent(
        "Consumo registrada",
      ),
    );
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe("/api/v1/customers/7/spends");
    const h = new Headers((init as RequestInit).headers);
    expect(h.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    expect(h.get("X-Requested-With")).toBe("papeleria-ui");
    expect(JSON.parse((init as RequestInit).body as string)).toEqual({
      amountCents: 250,
    });
  });

  it("reintenta con la MISMA clave tras un fallo de red y usa otra tras el éxito", async () => {
    const fetchMock = vi
      .spyOn(globalThis, "fetch")
      .mockRejectedValueOnce(new TypeError("network"))
      .mockResolvedValueOnce(ok(entry))
      .mockResolvedValueOnce(ok({ ...entry, id: 2 }));
    wrap(<MoneyForm customerId={7} op="spends" />);
    const user = userEvent.setup();
    const send = async () => {
      await user.clear(screen.getByLabelText("Importe"));
      await user.type(screen.getByLabelText("Importe"), "2,50");
      await user.click(screen.getByRole("button", { name: /Cobrar/ }));
    };
    await send();
    await waitFor(() =>
      expect(screen.getByRole("status")).toHaveTextContent(
        "No se pudo conectar",
      ),
    );
    await send();
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    await waitFor(() =>
      expect(screen.getByRole("status")).toHaveTextContent("registrada"),
    );
    await send();
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(3));

    const key = (i: number) =>
      new Headers((fetchMock.mock.calls[i][1] as RequestInit).headers).get(
        "Idempotency-Key",
      );
    expect(key(1)).toBe(key(0));
    expect(key(2)).not.toBe(key(0));
  });

  it("no permite enviar importes vacíos o con más de 2 decimales", async () => {
    wrap(<MoneyForm customerId={7} op="topups" />);
    const user = userEvent.setup();
    const btn = screen.getByRole("button", { name: /Recargar/ });
    expect(btn).toBeDisabled();
    await user.type(screen.getByLabelText("Importe"), "1,234");
    expect(btn).toBeDisabled();
    expect(screen.getByRole("alert")).toHaveTextContent("máximo 2 decimales");
  });
});

describe("Devoluciones", () => {
  it("registra la devolución directamente con su motivo", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
      ok({ ...entry, type: "REFUND", amountCents: -500 }),
    );
    wrap(<MoneyForm customerId={7} op="refunds" />);
    const user = userEvent.setup();
    await user.type(screen.getByLabelText("Importe"), "5");
    await user.type(screen.getByLabelText("Motivo (obligatorio)"), "cliente se va");
    await user.click(screen.getByRole("button", { name: /Devolver/ }));
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(JSON.parse((fetchMock.mock.calls[0][1] as RequestInit).body as string)).toEqual({
      amountCents: 500, note: "cliente se va",
    });
  });
});
