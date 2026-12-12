import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { api, download, friendly } from "../../api/client";
import type { Health, Settings } from "../../api/types";
import { useToast } from "../../components/Toast";
import { formatDateTime } from "../../lib/format";
import { formatCents } from "../../lib/money";

export function SettingsPage() {
  const qc = useQueryClient();
  const { notify } = useToast();
  const { data: settings } = useQuery({
    queryKey: ["settings"],
    queryFn: () => api<Settings>("/settings"),
  });
  const { data: health } = useQuery({
    queryKey: ["health"],
    queryFn: () => api<Health>("/health"),
  });
  const [form, setForm] = useState<Settings>({});

  useEffect(() => {
    if (settings) setForm(settings);
  }, [settings]);

  const save = useMutation({
    mutationFn: () => {
      const changed: Settings = {};
      for (const k of Object.keys(form))
        if (k !== "last_backup_at" && form[k] !== settings?.[k])
          changed[k] = form[k];
      return api<Settings>("/settings", { method: "PUT", body: changed });
    },
    onSuccess: (r) => {
      if (!r) return;
      qc.setQueryData(["settings"], r);
      qc.invalidateQueries({ queryKey: ["health"] });
      notify("Ajustes guardados.");
    },
    onError: (e) => notify(friendly(e), "error"),
  });

  const copy = useMutation({
    mutationFn: () =>
      download("/backup/download", "papeleria.sql", { method: "POST" }),
    onSuccess: () => notify("Copia descargada. Guárdala fuera de este PC."),
    onError: (e) => notify(friendly(e), "error"),
  });

  const runBackup = useMutation({
    mutationFn: () =>
      api<{ file: string }>("/backup/run", { method: "POST" }),
    onSuccess: (r) => {
      if (!r) return;
      qc.invalidateQueries({ queryKey: ["health"] });
      qc.invalidateQueries({ queryKey: ["settings"] });
      notify("Copia de seguridad creada.");
    },
    onError: (e) => notify(friendly(e), "error"),
  });

  if (!settings) return <p>Cargando…</p>;
  const dirty = Object.keys(form).some(
    (k) => k !== "last_backup_at" && form[k] !== settings[k],
  );
  const set = (k: string, v: string) => setForm((f) => ({ ...f, [k]: v }));

  return (
    <div className="stack-lg">
      <section className="view-heading">
        <h1>Ajustes</h1>
      </section>


      <form
        className="panel stack"
        aria-labelledby="neg-h"
        onSubmit={(e) => {
          e.preventDefault();
          if (dirty && !save.isPending) save.mutate();
        }}
      >
        <h2 id="neg-h">Negocio y umbrales</h2>
        <div className="grid-2">
          <div className="field">
            <label htmlFor="s1">
              Nombre del negocio (aparece en el ticket)
            </label>
            <input
              id="s1"
              value={form.business_name ?? ""}
              maxLength={100}
              onChange={(e) => set("business_name", e.target.value)}
            />
          </div>
          <div className="field">
            <label htmlFor="s2">Pie del ticket</label>
            <input
              id="s2"
              value={form.ticket_footer ?? ""}
              maxLength={300}
              onChange={(e) => set("ticket_footer", e.target.value)}
            />
          </div>
          <div className="field">
            <label htmlFor="s3">Saldo bajo (céntimos)</label>
            <input
              id="s3"
              inputMode="numeric"
              value={form.low_balance_cents ?? ""}
              onChange={(e) =>
                set("low_balance_cents", e.target.value.replace(/\D/g, ""))
              }
            />
            <small className="muted">
              {formatCents(Number(form.low_balance_cents || 0))}
            </small>
          </div>
          <div className="field">
            <label htmlFor="s4">Días para considerar inactivo</label>
            <input
              id="s4"
              inputMode="numeric"
              value={form.inactive_days ?? ""}
              onChange={(e) =>
                set("inactive_days", e.target.value.replace(/\D/g, ""))
              }
            />
          </div>
        </div>
        <h2>Copias de seguridad</h2>
        <div className="grid-2">
          <div className="field">
            <label htmlFor="s5">
              Carpeta de destino en el servidor
            </label>
            <input
              id="s5"
              value={form.backup_dir ?? ""}
              onChange={(e) => set("backup_dir", e.target.value)}
            />
          </div>
          <div className="field">
            <label htmlFor="s6">Copia diaria automática</label>
            <select
              id="s6"
              value={form.backup_enabled ?? "false"}
              onChange={(e) => set("backup_enabled", e.target.value)}
            >
              <option value="false">Desactivada</option>
              <option value="true">Activada (22:00)</option>
            </select>
          </div>
        </div>
        <button
          type="submit"
          className="btn primary"
          disabled={!dirty || save.isPending}
        >
          Guardar ajustes
        </button>
      </form>

      <section className="panel stack" aria-labelledby="bk-h">
        <h2 id="bk-h">Estado de las copias</h2>
        <p>
          {health?.backup.configured ? (
            "Copia diaria activa."
          ) : (
            <strong>Sin copia de seguridad configurada.</strong>
          )}{" "}
          Última copia:{" "}
          {settings.last_backup_at
            ? formatDateTime(settings.last_backup_at)
            : "nunca"}
          .
        </p>
        <div className="actions left">
          <button
            type="button"
            className="btn secondary"
            disabled={copy.isPending}
            onClick={() => copy.mutate()}
          >
            Descargar copia ahora
          </button>
          <button
            type="button"
            className="btn secondary"
            disabled={!health?.backup.configured || runBackup.isPending}
            onClick={() => runBackup.mutate()}
          >
            Ejecutar copia en la carpeta de destino
          </button>
        </div>
      </section>
    </div>
  );
}
