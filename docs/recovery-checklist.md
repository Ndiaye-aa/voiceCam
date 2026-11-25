# Roteiro de recuperação (rodar a cada release)

Critério único (RNF05): **ao final de cada cenário, o microfone da câmera está no modo original e não há
restauração pendente** (Diagnóstico > Microfone da câmera).

| # | Cenário (SDD, seção 9) | Como provocar | Esperado |
|---|---|---|---|
| 1 | App trava durante a gravação | iniciar por voz; `adb shell am force-stop dev.ndiaye.voicecam`; abrir o app | restaurado ao abrir |
| 2 | Usuário fecha a câmera na mão | iniciar por voz; botão Home | volta para Espera, restaurado em ~2,5 s |
| 3 | Usuário para na própria câmera | iniciar por voz; tocar em parar na tela | restaurado após salvar |
| 4 | Shizuku parado antes de "iniciar" | parar o Shizuku; dizer "iniciar gravação" | 3 vibrações longas; notificação "Shizuku parado"; câmera não abre |
| 5 | Shizuku cai no meio da gravação | iniciar; parar o Shizuku; dizer "parar gravação" | notificação persistente "Microfone da câmera desativado"; ao religar o Shizuku, restaura sozinho |
| 6 | Gravação esquecida | tempo máximo = 1 min; iniciar e esperar | para sozinha; notificação de tempo limite; restaurado |
| 7 | Acessibilidade desativada no meio | iniciar; desligar a acessibilidade | observador publica CLOSED; restaurado |
| 8 | Botão não encontrado | trocar um id em `SamsungSelectors` por um inexistente e remover o texto | erro por vibração; aborta e restaura |
| 9 | Escuta parada no meio | iniciar; "Parar escuta" na notificação | restaurado no encerramento |
| 10 | Restauração manual | provocar o 5 sem religar o Shizuku; religar e tocar "Restaurar agora" | restaurado |
