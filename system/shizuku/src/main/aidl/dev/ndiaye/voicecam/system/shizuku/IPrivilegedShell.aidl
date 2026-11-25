package dev.ndiaye.voicecam.system.shizuku;

// UserService do Shizuku: roda num processo separado com uid "shell" (privilégios do ADB).
interface IPrivilegedShell {
    // Código reservado pelo Shizuku para encerrar o UserService.
    void destroy() = 16777114;

    // Executa o comando (sem shell intermediário). Retorno: "<exit code>\n<stdout+stderr>".
    String exec(in String[] command) = 1;
}
