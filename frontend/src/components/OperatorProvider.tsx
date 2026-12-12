import { createContext, useContext, useEffect, useState, type ReactNode } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, friendly } from "../api/client";
import type { Me } from "../api/types";

const OperatorContext = createContext<(() => void) | null>(null);

export function useChangeOperator() {
  const change = useContext(OperatorContext);
  if (!change) throw new Error("Falta OperatorProvider");
  return change;
}

export function OperatorProvider({ children }: { children: ReactNode }) {
  const client = useQueryClient();
  const [choosing, setChoosing] = useState(false);
  const [name, setName] = useState("");
  const me = useQuery({ queryKey: ["me"], queryFn: () => api<Me>("/me") });
  const identify = useMutation({
    mutationFn: () => api<Me>("/operators", { body: { name: name.trim() } }),
    onSuccess: (operator) => {
      client.clear();
      client.setQueryData(["me"], operator);
      setName("");
      setChoosing(false);
    },
  });

  useEffect(() => {
    const requireOperator = () => {
      client.setQueryData(["me"], { operatorRequired: true });
      setChoosing(true);
    };
    window.addEventListener("operator-required", requireOperator);
    return () => window.removeEventListener("operator-required", requireOperator);
  }, [client]);

  if (me.isPending) return <p role="status">Cargando…</p>;
  if (me.isError) return (
    <main className="operator-entry">
      <section className="panel stack">
        <p role="alert">{friendly(me.error)}</p>
        <button className="btn primary" onClick={() => me.refetch()}>Reintentar</button>
      </section>
    </main>
  );

  if (choosing || me.data.operatorRequired) return (
    <main className="operator-entry">
      <form className="panel stack" onSubmit={(event) => {
        event.preventDefault();
        if (name.trim() && !identify.isPending) identify.mutate();
      }}>
        <h1>{choosing ? "Cambiar operario" : "Bienvenido a Librería Punto Aparte"}</h1>
        <p>Indica tu nombre para registrar las operaciones que realices.</p>
        <div className="field">
          <label htmlFor="operator-name">Nombre del operario</label>
          <input id="operator-name" value={name} onChange={(event) => setName(event.target.value)}
            autoFocus autoComplete="name" maxLength={100} required disabled={identify.isPending} />
        </div>
        {identify.isError && <p className="field-error" role="alert">{friendly(identify.error)}</p>}
        <div className="actions left">
          <button type="submit" className="btn primary" disabled={!name.trim() || identify.isPending}>
            {identify.isPending ? "Guardando…" : "Continuar"}
          </button>
          {choosing && !me.data.operatorRequired && <button type="button" className="btn secondary"
            disabled={identify.isPending} onClick={() => setChoosing(false)}>Cancelar</button>}
        </div>
      </form>
    </main>
  );

  return <OperatorContext.Provider value={() => { identify.reset(); setChoosing(true); }}>
    {children}
  </OperatorContext.Provider>;
}
