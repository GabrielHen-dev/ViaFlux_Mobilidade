package br.com.viaflux.api.usuario;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.BeanUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

class UsuarioAdminServiceTests {

    private static final UUID ADMIN = UUID.randomUUID();

    private final UsuarioRepository usuarios = mock(UsuarioRepository.class);
    private final PerfilRepository perfis = mock(PerfilRepository.class);
    private final ApplicationEventPublisher eventos = mock(ApplicationEventPublisher.class);
    private final OrganizacaoRepository organizacoes = mock(OrganizacaoRepository.class);
    private final UsuarioAdminService servico = new UsuarioAdminService(usuarios, perfis, organizacoes,
            mock(DepartamentoRepository.class), eventos);

    @BeforeEach
    void preparar() {
        given(perfis.findAllById(any())).willAnswer(invocacao -> {
            Set<String> codigos = invocacao.getArgument(0);
            return codigos.stream().map(UsuarioAdminServiceTests::perfil).toList();
        });
        given(usuarios.findByEmail(anyString())).willReturn(Optional.empty());
        given(usuarios.save(any(Usuario.class))).willAnswer(invocacao -> comId(invocacao.getArgument(0)));
    }

    @Test
    void convidaUsuarioSemSenhaEPublicaOConvite() {
        UsuarioAdminResponse criado = servico.criar(
                new CriarUsuarioRequest(" Paula Atendente ", "Paula@ViaFlux.local", Set.of("ATENDENTE"), null, Set.of()), ADMIN);

        assertThat(criado.nome()).isEqualTo("Paula Atendente");
        assertThat(criado.email()).isEqualTo("paula@viaflux.local");
        assertThat(criado.convitePendente()).isTrue();
        then(eventos).should().publishEvent(new ConviteSolicitado(criado.id(), ADMIN));
    }

    @Test
    void naoConvidaEmailJaCadastrado() {
        given(usuarios.findByEmail("paula@viaflux.local")).willReturn(Optional.of(pendente()));

        ResponseStatusException erro = catchThrowableOfType(ResponseStatusException.class, () -> servico.criar(
                new CriarUsuarioRequest("Paula", "paula@viaflux.local", Set.of("ATENDENTE"), null, Set.of()), ADMIN));

        assertThat(erro.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        then(eventos).should(never()).publishEvent(any(Object.class));
    }

    @Test
    void reenviaConviteSomenteParaUsuarioAtivoComConvitePendente() {
        Usuario paula = pendente();
        given(usuarios.findById(paula.getId())).willReturn(Optional.of(paula));

        assertThat(servico.reenviarConvite(paula.getId(), ADMIN).convitePendente()).isTrue();
        then(eventos).should().publishEvent(new ConviteSolicitado(paula.getId(), ADMIN));

        paula.alterarAtivo(false);
        assertThat(status(() -> servico.reenviarConvite(paula.getId(), ADMIN))).isEqualTo(HttpStatus.BAD_REQUEST);

        paula.alterarAtivo(true);
        paula.atualizarSenhaHash("hash");
        assertThat(status(() -> servico.reenviarConvite(paula.getId(), ADMIN))).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void trocarOEmailDeConvitePendenteEnviaConviteNovo() {
        Usuario paula = pendente();
        given(usuarios.findById(paula.getId())).willReturn(Optional.of(paula));

        servico.atualizar(paula.getId(), new AtualizarUsuarioRequest("Paula Souza", "paula@viaflux.local",
                Set.of("ATENDENTE"), null, Set.of()), ADMIN);
        then(eventos).should(never()).publishEvent(any(Object.class));

        servico.atualizar(paula.getId(), new AtualizarUsuarioRequest("Paula Souza", "paula.souza@viaflux.local",
                Set.of("ATENDENTE"), null, Set.of()), ADMIN);
        then(eventos).should().publishEvent(new ConviteSolicitado(paula.getId(), ADMIN));
        assertThat(paula.getEmail()).isEqualTo("paula.souza@viaflux.local");
    }

    @Test
    void convidaClienteSemOrganizacao() {
        UsuarioAdminResponse criado = servico.criar(convite("CLIENTE", null), ADMIN);

        assertThat(criado.organizacao()).isNull();
        then(eventos).should().publishEvent(new ConviteSolicitado(criado.id(), ADMIN));
    }

    @Test
    void editaClienteSemOrganizacaoEDesfazOVinculo() {
        Usuario rita = comId(new Usuario("Rita", "rita@cliente.test", "hash", Set.of(perfil("CLIENTE")),
                organizacao(TipoOrganizacao.CLIENTE), Set.of()));
        given(usuarios.findById(rita.getId())).willReturn(Optional.of(rita));

        servico.atualizar(rita.getId(), edicaoSemOrganizacao("Rita"), ADMIN);
        assertThat(rita.getOrganizacao()).isNull();

        servico.atualizar(rita.getId(), edicaoSemOrganizacao("Rita Souza"), ADMIN);
        assertThat(rita.getNome()).isEqualTo("Rita Souza");
    }

    @Test
    void clienteSoAceitaOrganizacaoDoTipoCliente() {
        Organizacao transportadora = organizacao(TipoOrganizacao.CLIENTE);
        Organizacao guincho = organizacao(TipoOrganizacao.FORNECEDOR);

        assertThat(servico.criar(convite("CLIENTE", transportadora.getId()), ADMIN).organizacao().id())
                .isEqualTo(transportadora.getId());
        assertThat(status(() -> servico.criar(convite("CLIENTE", guincho.getId()), ADMIN))).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GESTOR_FROTA", "FORNECEDOR"})
    void gestorDeFrotaEFornecedorExigemOrganizacao(String perfil) {
        assertThat(status(() -> servico.criar(convite(perfil, null), ADMIN))).isEqualTo(HttpStatus.BAD_REQUEST);
        then(usuarios).should(never()).save(any(Usuario.class));
    }

    private static CriarUsuarioRequest convite(String perfil, UUID organizacaoId) {
        return new CriarUsuarioRequest("Rita", "rita@cliente.test", Set.of(perfil), organizacaoId, Set.of());
    }

    private static AtualizarUsuarioRequest edicaoSemOrganizacao(String nome) {
        return new AtualizarUsuarioRequest(nome, "rita@cliente.test", Set.of("CLIENTE"), null, Set.of());
    }

    private Organizacao organizacao(TipoOrganizacao tipo) {
        Organizacao organizacao = new Organizacao("Empresa " + tipo, tipo);
        ReflectionTestUtils.setField(organizacao, "id", UUID.randomUUID());
        given(organizacoes.findById(organizacao.getId())).willReturn(Optional.of(organizacao));
        return organizacao;
    }

    private Usuario pendente() {
        return comId(Usuario.convidado("Paula Atendente", "paula@viaflux.local", Set.of(perfil("ATENDENTE")), null, Set.of()));
    }

    private static Usuario comId(Usuario usuario) {
        if (usuario.getId() == null) {
            ReflectionTestUtils.setField(usuario, "id", UUID.randomUUID());
        }
        return usuario;
    }

    private static HttpStatus status(Runnable acao) {
        return (HttpStatus) catchThrowableOfType(ResponseStatusException.class, acao::run).getStatusCode();
    }

    private static Perfil perfil(String codigo) {
        Perfil perfil = BeanUtils.instantiateClass(Perfil.class);
        ReflectionTestUtils.setField(perfil, "codigo", codigo);
        ReflectionTestUtils.setField(perfil, "descricao", codigo);
        return perfil;
    }
}
