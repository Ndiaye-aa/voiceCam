# Roteiro de recuperação (rodar a cada release)

Desde o [ADR-009](adr-009-camera-com-microfone.md) o VoiceCam não mexe mais no microfone da câmera: não há nada a
restaurar. Critério único: **ao final de cada cenário, o app volta para Espera e continua ouvindo**
(Diagnóstico > "Estado: IDLE" e um novo "ei câmera, iniciar gravação" funciona).

| # | Cenário (SDD, seção 9) | Como provocar | Esperado |
|---|---|---|---|
| 1 | App trava durante a gravação | iniciar por voz; `adb shell am force-stop dev.ndiaye.voicecam`; abrir o app e iniciar a escuta | a câmera segue gravando; o app abre em Espera. "parar gravação" por voz é **recusado** (gravação de fora do app): parar na tela. Depois, religar a acessibilidade (o `force-stop` a desliga) |
| 2 | Usuário fecha a câmera na mão | iniciar por voz; botão Home | volta para Espera na hora |
| 3 | Usuário para na própria câmera | iniciar por voz; tocar em parar na tela | volta para Espera na hora |
| 4 | Gravação esquecida | tempo máximo = 1 min; iniciar e esperar | para sozinha; notificação de tempo limite; Espera |
| 5 | Acessibilidade desativada no meio | iniciar; desligar a acessibilidade | observador publica CLOSED; Espera; a gravação continua até parar na tela; aviso "acessibilidade desativada" na notificação |
| 6 | Botão não encontrado | trocar um id em `SamsungSelectors` por um inexistente e remover o texto | vibração de erro; notificação "Botão da câmera não encontrado"; Espera |
| 7 | Câmera não fica pronta | dizer "iniciar gravação" com a câmera presa num menu | após 8 s: vibração de erro; notificação "A câmera não começou a gravar"; Espera |
| 8 | Escuta parada no meio | iniciar; "Parar escuta" na notificação | o app não toca na câmera; a gravação continua até parar na tela |
| 9 | Sistema silencia o VoiceCam | com a escuta ligada, fazer uma ligação de voz (WhatsApp ou telefone) | log "o sistema está silenciando a escuta"; vibração de erro; notificação persistente "VoiceCam não está ouvindo". Ao desligar a ligação, a notificação some |
