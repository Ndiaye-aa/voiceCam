# VoiceCam

Controla a gravação de vídeo da câmera nativa do Galaxy S25 por comando de voz, 100% offline.
Uso pessoal, sem Google Play. Arquitetura e decisões: `SDD — VoiceCam ….pdf`, atualizado pelo
[ADR-009](docs/adr-009-camera-com-microfone.md) (a câmera grava com o próprio microfone; sem Shizuku).

```
"ei câmera" + "iniciar gravação" | "pausar gravação" | "continuar gravação" | "parar gravação"
```

O vídeo sai **com áudio**. Os comandos falados ficam audíveis nele.

## Estado

| Fase | Situação |
|---|---|
| 0 — Spike | E1 feito no S25 FE (2026-11-24) e levou ao ADR-009; E2, E4, E5, E8 pendentes: `docs/spike-results.md` |
| 1 — Esqueleto multi-módulo, CI | feito |
| M1 — Domínio (máquina de estados, controlador) | feito, com testes |
| M2a — Modelo da palavra de ativação | ferramentas em `tools/wakeword`; treino pendente (fallback Vosk ativo) |
| M2b — Pipeline de voz | feito; reconhecimento confirmado no S25 FE; medir no E4/E5 |
| M3 — Câmera Samsung | seletores **candidatos**: leitura de estado confirmada no S25 FE; cliques e pausa no E2 |
| M4 — Microfone da câmera via Shizuku | **removido** (ADR-009) |
| M5 — Configuração e diagnóstico | feito |
| M6 — Áudio no vídeo | já incluso desde o ADR-009 |

## Módulos

| Módulo | Conteúdo | Depende de |
|---|---|---|
| `:core:domain` | modelo, ports, `RecordingMachine` (redutor puro) — JVM puro, sem `android.*` | nada |
| `:core:app` | `RecordingController`, `VoiceCommandPipeline` (2 estágios) | domínio |
| `:audio` | `AudioPipeline`, openWakeWord (ONNX), Vosk | domínio, core:app |
| `:camera:samsung` | `SamsungSelectors`, controlador e observador por acessibilidade | domínio |
| `:service` | Foreground Service de microfone, AccessibilityService, notificações, log | adapters |
| `:app` | grafo de dependências, tela de diagnóstico | todos |

## Build

Requisitos: JDK 17+ e Android SDK 35.

```bash
./tools/fetch-models.sh          # Vosk pt-BR + openWakeWord (fora do git)
./gradlew test testDebugUnitTest # testes de JVM
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk (só arm64)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Configuração no S25 (uma vez)

1. Abrir o VoiceCam e seguir o checklist: microfone, notificações, acessibilidade, bateria "Sem restrições".
2. **Obrigatório:** na câmera Samsung, desligar o comando de voz dela (Configurações > Métodos de disparo).
   A câmera grava com o microfone e ouviria os mesmos comandos. Só dá para desligar fora de ligações.
3. Tocar em **Iniciar escuta** (precisa ser com o app aberto: regra do Android 14+).

Após reiniciar o celular: abrir o app e tocar em **Iniciar escuta** (aparece uma notificação lembrando).

## Retorno por vibração

| Padrão | Significado |
|---|---|
| · (curto) | palavra de ativação ouvida; janela de 3 s aberta |
| ·· | comando aceito |
| — (longo) | comando inválido para o estado atual |
| — — — | falha (câmera, microfone) |

## Garantias

- **A máquina nunca fica presa.** Todo caminho de saída (parada, câmera fechada, falha, tempo limite) passa por
  uma única função que volta para Espera; um teste explora exaustivamente sequências de eventos e verifica que
  todas terminam em Espera.
- **Aviso se o sistema silenciar a escuta.** O VoiceCam depende de o Android não silenciá-lo enquanto a câmera
  grava (verdade no S25 FE / Android 17). Se `isClientSilenced` ficar `true` (outra versão do Android, uma ligação),
  o app vibra erro e mostra "VoiceCam não está ouvindo" até voltar ao normal.

Roteiro manual: `docs/recovery-checklist.md`.
