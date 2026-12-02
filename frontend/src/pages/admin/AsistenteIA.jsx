import { useEffect, useRef, useState } from 'react';
import { api, fecha, mensajeError } from '../../api.js';

// Las llamadas a la IA pueden tardar (el agente consulta varias herramientas): tiempo de espera amplio.
const LARGO = { timeout: 120000 };

/** Muestra el Markdown simple que devuelven los agentes como elementos React (sin HTML inyectado). */
export function TextoAgente({ texto }) {
  const limpiar = (s) => s.replace(/\*\*(.+?)\*\*/g, '$1').replace(/`/g, '');
  return (
    <div className="texto-agente">
      {(texto || '').split('\n').map((l, i) => {
        if (/^#{1,3}\s/.test(l)) return <h3 key={i}>{limpiar(l.replace(/^#+\s/, ''))}</h3>;
        if (!l.trim()) return null;
        return <p key={i}>{limpiar(l)}</p>;
      })}
    </div>
  );
}

export default function AsistenteIA() {
  const [estado, setEstado] = useState(null);
  const [informe, setInforme] = useState(null);
  const [vigiaCargando, setVigiaCargando] = useState(false);
  const [vigiaError, setVigiaError] = useState('');
  const [mensajes, setMensajes] = useState([]);
  const [texto, setTexto] = useState('');
  const [enviando, setEnviando] = useState(false);
  const finRef = useRef(null);

  useEffect(() => {
    api.get('/api/admin/agentes/estado').then((r) => setEstado(r.data)).catch((e) => setEstado({ error: mensajeError(e) }));
    api.get('/api/admin/agentes/informes/ultimo').then((r) => setInforme(r.data)).catch(() => setInforme(null));
  }, []);

  useEffect(() => { finRef.current?.scrollIntoView?.({ behavior: 'smooth', block: 'end' }); }, [mensajes]);

  async function ejecutarVigia() {
    setVigiaCargando(true);
    setVigiaError('');
    try {
      const r = await api.post('/api/admin/agentes/vigia/ejecutar', null, LARGO);
      setInforme(r.data);
      if (r.data.resultado !== 'EXITOSO') setVigiaError(r.data.contenido);
    } catch (e) {
      setVigiaError(mensajeError(e));
    } finally {
      setVigiaCargando(false);
    }
  }

  async function enviar(e) {
    e.preventDefault();
    const m = texto.trim();
    if (!m || enviando) return;
    setTexto('');
    setMensajes((l) => [...l, { rol: 'yo', texto: m }]);
    setEnviando(true);
    try {
      const r = await api.post('/api/admin/agentes/asistente/chat', { mensaje: m }, LARGO);
      setMensajes((l) => [...l, { rol: 'ia', texto: r.data.respuesta, propuestas: (r.data.propuestas || []).map((p) => ({ ...p, estado: 'PENDIENTE' })) }]);
    } catch (err) {
      setMensajes((l) => [...l, { rol: 'error', texto: mensajeError(err) }]);
    } finally {
      setEnviando(false);
    }
  }

  async function decidir(idMensaje, propuesta, accion) {
    const marcar = (estadoNuevo, detalle) => setMensajes((l) => l.map((msg, i) => (i !== idMensaje ? msg : {
      ...msg, propuestas: msg.propuestas.map((p) => (p.id === propuesta.id ? { ...p, estado: estadoNuevo, detalle } : p)),
    })));
    marcar('PROCESANDO');
    try {
      await api.post(`/api/admin/agentes/asistente/acciones/${propuesta.id}/${accion}`);
      marcar(accion === 'confirmar' ? 'APLICADA' : 'RECHAZADA');
    } catch (e) {
      marcar('ERROR', mensajeError(e));
    }
  }

  async function nuevaConversacion() {
    await api.delete('/api/admin/agentes/asistente/conversacion').catch(() => {});
    setMensajes([]);
  }

  const iaOff = estado && !estado.iaHabilitada;

  return (
    <>
      <h1>Asistente IA</h1>
      {estado?.error && <p className="estado error" role="alert">{estado.error}</p>}
      {iaOff && <p className="estado error" role="alert">La IA no está configurada en el servidor (falta GEMINI_API_KEY o IA_PROVEEDOR=ollama).</p>}
      {estado?.iaHabilitada && <p className="nota">Modelo: {estado.modelo} · Las acciones solo se aplican cuando pulsas <b>Confirmar</b>.</p>}

      <section className="card pad">
        <div className="agente-cab">
          <div>
            <h2>Agente 1 · Vigía de inventario y ventas <span className="etiqueta-agente">Automático</span></h2>
            <p className="nota">Se ejecuta solo todos los días y deja este informe con recomendaciones.</p>
          </div>
          <button className="btn sec" onClick={ejecutarVigia} disabled={vigiaCargando || iaOff}>
            {vigiaCargando ? 'Analizando…' : 'Analizar ahora'}
          </button>
        </div>
        {vigiaError && <p className="estado error" role="alert">{vigiaError}</p>}
        {informe ? (
          <>
            <p className="nota">Informe #{informe.id} · {fecha(informe.creadoEn)} · {informe.origen === 'AUTOMATICO' ? 'programado' : 'manual'}</p>
            <TextoAgente texto={informe.contenido} />
          </>
        ) : <p className="nota">Todavía no hay informes. Pulsa “Analizar ahora”.</p>}
      </section>

      <section className="card pad">
        <div className="agente-cab">
          <div>
            <h2>Agente 2 · Asistente del administrador <span className="etiqueta-agente">Semiautomático</span></h2>
            <p className="nota">Pregunta o pide cambios. Ej.: “¿qué debo reabastecer?”, “aplica la recomendación 1”, “pon en promoción el producto 5 a 20000”.</p>
          </div>
          {mensajes.length > 0 && <button className="btn sec" onClick={nuevaConversacion}>Nueva conversación</button>}
        </div>
        <div className="chat" aria-live="polite">
          {mensajes.map((m, i) => (
            <div key={i} className={`burbuja ${m.rol}`}>
              {m.rol === 'ia' ? <TextoAgente texto={m.texto} /> : <p>{m.texto}</p>}
              {m.propuestas?.map((p) => (
                <div key={p.id} className="propuesta">
                  <p><b>Propuesta:</b> {p.descripcion}</p>
                  {p.estado === 'PENDIENTE' && (
                    <div className="acciones">
                      <button className="btn" onClick={() => decidir(i, p, 'confirmar')}>Confirmar</button>
                      <button className="btn sec" onClick={() => decidir(i, p, 'rechazar')}>Rechazar</button>
                    </div>
                  )}
                  {p.estado === 'PROCESANDO' && <p className="nota">Procesando…</p>}
                  {p.estado === 'APLICADA' && <p className="ok">✔ Aplicada y registrada en auditoría</p>}
                  {p.estado === 'RECHAZADA' && <p className="nota">Rechazada</p>}
                  {p.estado === 'ERROR' && <p className="estado error">{p.detalle}</p>}
                </div>
              ))}
            </div>
          ))}
          {enviando && <div className="burbuja ia"><p className="nota">Pensando y consultando datos…</p></div>}
          <div ref={finRef} />
        </div>
        <form className="chat-form" onSubmit={enviar}>
          <label htmlFor="msg-ia" className="skip">Mensaje para el asistente</label>
          <input id="msg-ia" value={texto} maxLength={1000} onChange={(e) => setTexto(e.target.value)}
            placeholder="Escribe tu pregunta o instrucción…" disabled={enviando || iaOff} />
          <button className="btn" disabled={enviando || iaOff || !texto.trim()}>Enviar</button>
        </form>
      </section>
    </>
  );
}
