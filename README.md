# VoiceCam

Controla a gravação de vídeo da câmera nativa do Galaxy S25 por comando de voz, 100% offline.
Uso pessoal, sem Google Play. Arquitetura e decisões: `SDD — VoiceCam ….pdf`.

```
"ei câmera" + "iniciar gravação" | "pausar gravação" | "continuar gravação" | "parar gravação"
```

## Estado

| Fase | Situação |
|---|---|
| 0 — Spike (E1, E2, E3, E4, E5, E8) | **pendente**: roteiro em `docs/spike-results.md` |
| 1 — Esqueleto multi-módulo, CI | feito |
| M1 — Domínio (máquina de estados, controlador) | feito, com testes |
| M2a — Modelo da palavra de ativação | ferramentas em `tools/wakeword`; treino pendente (fallback Vosk ativo) |
| M2b — Pipeline de voz | feito; validar no aparelho (E4/E5) |
| M3 — Câmera Samsung | feito com seletores **candidatos**; confirmar ids no E2 |
| M4 — Microfone da câmera via Shizuku | feito, com testes; validar no E1/E3 |
| M5 — Configuração e diagnóstico | feito |
| M6 — Áudio (fase 2) | fora do MVP (questão aberta 6 do SDD) |

## Módulos

| Módulo | Conteúdo | Depende de |
|---|---|---|
| `:core:domain` | modelo, ports, `RecordingMachine` (redutor puro) — JVM puro, sem `android.*` | nada |
| `:core:app` | `RecordingController`, `VoiceCommandPipeline` (2 estágios) | domínio |
| `:audio` | `AudioPipeline`, openWakeWord (ONNX), Vosk | domínio, core:app |
| `:camera:samsung` | `SamsungSelectors`, controlador e observador por acessibilidade | domínio |
| `:system:shizuku` | `AppOpsCameraMicGate`, `PrivilegedShellService` (UserService) | domínio, Shizuku |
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

1. Instalar o [Shizuku](https://shizuku.rikka.app/) e iniciá-lo pela depuração sem fio.
2. Abrir o VoiceCam e seguir o checklist: microfone, notificações, acessibilidade, permissão do Shizuku,
   bateria "Sem restrições".
3. Na câmera Samsung, desligar o comando de voz próprio dela (para dois sistemas não ouvirem ao mesmo tempo).
4. Tocar em **Iniciar escuta** (precisa ser com o app aberto: regra do Android 14+).

Após reiniciar o celular: iniciar o Shizuku de novo e abrir o app (aparece uma notificação lembrando).

## Retorno por vibração

| Padrão | Significado |
|---|---|
| · (curto) | palavra de ativação ouvida; janela de 3 s aberta |
| ·· | comando aceito |
| — (longo) | comando inválido para o estado atual |
| — — — | falha (câmera, Shizuku, microfone) |

## Garantia de segurança (RNF05)

O microfone da câmera nunca pode ficar desativado por acidente:

- a marca "restauração pendente" (com o modo **original** do usuário) é gravada com `commit()` antes do `appops set`;
- todo caminho de saída do domínio passa por uma única função de compensação; um teste explora
  exaustivamente sequências de eventos e verifica que todas terminam com o microfone restaurado;
- ao abrir o app ou o serviço, `restoreIfPending()` desfaz qualquer travamento anterior;
- se o Shizuku estiver fora, a restauração é refeita sozinha quando ele voltar;
- o diagnóstico tem "Restaurar microfone da câmera agora" e a notificação persistente tem a mesma ação.

Roteiro manual: `docs/recovery-checklist.md`.
