import { useQuery } from "@tanstack/react-query";
import { api, qs } from "../api/client";
import type { Customer, LedgerPage } from "../api/types";

export function useCustomer(id: number | undefined) {
  return useQuery({
    queryKey: ["customer", id],
    queryFn: ({ signal }) => api<Customer>(`/customers/${id}`, { signal }),
    enabled: id !== undefined && Number.isFinite(id),
  });
}

export function useLedger(
  params: Record<string, string | number | boolean | undefined>,
  enabled = true,
) {
  return useQuery({
    queryKey: ["ledger", params],
    queryFn: ({ signal }) => api<LedgerPage>(`/ledger${qs(params)}`, { signal }),
    enabled,
    placeholderData: (prev) => prev,
  });
}
