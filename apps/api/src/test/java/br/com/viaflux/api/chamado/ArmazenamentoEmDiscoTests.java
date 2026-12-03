package br.com.viaflux.api.chamado;

import br.com.viaflux.api.chamado.anexo.AnexosProperties;
import br.com.viaflux.api.chamado.anexo.ArmazenamentoEmDisco;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ArmazenamentoEmDiscoTests {

    private static final byte[] FOTO = {1, 2, 3};

    @TempDir
    private Path diretorio;
    private ArmazenamentoEmDisco armazenamento;

    @BeforeEach
    void preparar() {
        armazenamento = new ArmazenamentoEmDisco(new AnexosProperties(diretorio.resolve("anexos"), 1));
    }

    @Test
    void criaAPastaDoClienteELeOArquivoDeVolta() throws IOException {
        armazenamento.guardar("cliente-1/foto", new ByteArrayInputStream(FOTO));

        assertThat(diretorio.resolve("anexos/cliente-1/foto")).hasBinaryContent(FOTO);
        try (InputStream dados = armazenamento.abrir("cliente-1/foto")) {
            assertThat(dados.readAllBytes()).isEqualTo(FOTO);
        }
    }

    @Test
    void continuaAbrindoAnexosAntigosGravadosForaDePasta() throws IOException {
        Files.createDirectories(diretorio.resolve("anexos"));
        Files.write(diretorio.resolve("anexos/anexo-antigo"), FOTO);

        try (InputStream dados = armazenamento.abrir("anexo-antigo")) {
            assertThat(dados.readAllBytes()).isEqualTo(FOTO);
        }
    }

    @Test
    void recusaCaminhoForaDoDiretorio() {
        assertThatThrownBy(() -> armazenamento.guardar("../fora", new ByteArrayInputStream(FOTO)))
                .isInstanceOf(ErroDeChamado.class);
        assertThat(diretorio.resolve("fora")).doesNotExist();
    }
}
