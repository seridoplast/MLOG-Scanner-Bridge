# MLOG Scanner Bridge

**Seridóplast Atacadista | Tecnologia e Operações**

![Version](https://img.shields.io/badge/Bridge-4.2.3-blue)
![Central](https://img.shields.io/badge/Central-4.0.14-red)
![Platform](https://img.shields.io/badge/Platform-Android%20%7C%20Windows-3DDC84)
![License](https://img.shields.io/badge/License-Proprietary-lightgrey)

## Sobre o projeto

O **MLOG Scanner Bridge** é uma solução corporativa desenvolvida para otimizar os processos logísticos da Seridóplast Atacadista, integrando coletores de dados Android ao ambiente operacional do MLOG.

O projeto proporciona maior agilidade na leitura de códigos de barras, estabilidade operacional, monitoramento de produtividade e gerenciamento centralizado dos dispositivos utilizados nas atividades de separação e conferência de mercadorias.

A solução é composta por dois sistemas integrados:

- **MLOG Scanner Bridge:** aplicativo Android responsável pela integração operacional dos coletores.
- **Central de Operações:** plataforma de gerenciamento, monitoramento e distribuição de atualizações.

## Principais funcionalidades

### Integração operacional

- Leitura e transmissão de códigos de barras.
- Integração com o ambiente MLOG.
- Comunicação híbrida via TCP local e ADB Wi-Fi.
- Agente local de processamento.
- Recuperação automática de conexões.
- Operação com contingência offline.
- Compatibilidade com coletores homologados e modo Zebra.

### Gestão de produtividade

- Contabilização de itens únicos por nota.
- Identificação e acompanhamento de operadores.
- Monitoramento de notas separadas.
- Indicadores de produtividade individual.
- Tempo médio entre leituras.
- Rankings de separadores e conferentes.
- Histórico operacional.
- Visualização de rankings em dispositivos móveis e televisores.

### Gerenciamento de dispositivos

- Identificação individual dos coletores.
- Monitoramento de disponibilidade.
- Acompanhamento das versões instaladas.
- Identificação de dispositivos desatualizados.
- Distribuição centralizada de atualizações.
- Liberação de versões por dispositivo.
- Gerenciamento do catálogo interno de APKs.
- Histórico de instalações.

### Diagnóstico e confiabilidade

- Monitoramento da integridade das conexões.
- Registro de falhas operacionais.
- Monitoramento das configurações de depuração do Android.
- Identificação de falhas de autenticação.
- Recuperação do agente local.
- Exportação de diagnósticos em ZIP.
- Envio de diagnósticos à Central de Operações.

## Arquitetura

```text
                 REPOSITÓRIO PRIVADO
                    GitHub Actions
                          |
                 Compilação e assinatura
                          |
                          v
                 CENTRAL DE OPERAÇÕES
                 Windows Server / Go
                          |
                  Rede corporativa
                          |
          +---------------+---------------+
          |               |               |
          v               v               v
      COLETOR 01      COLETOR 02      COLETOR N
      Android         Android         Android
          |               |               |
          v               v               v
         MLOG            MLOG            MLOG
```

A arquitetura prioriza a autonomia operacional dos dispositivos, reduzindo a dependência de conexões externas e mantendo a administração dos recursos dentro da infraestrutura corporativa.

## Distribuição de atualizações

As atualizações são gerenciadas exclusivamente pela Central de Operações.

O processo de distribuição segue as seguintes etapas:

1. Compilação e assinatura do APK.
2. Importação da versão na Central.
3. Liberação administrativa.
4. Disponibilização aos coletores autorizados.
5. Instalação e confirmação da versão.
6. Acompanhamento da situação da frota.

Os coletores não necessitam de acesso direto ao repositório GitHub para consultar as versões disponibilizadas pela Central.

## Tecnologias utilizadas

| Componente | Tecnologia |
|---|---|
| Aplicativo mobile | Android / Java |
| Compilação mobile | Gradle |
| Central de Operações | Go |
| Interface web | HTML, CSS e JavaScript |
| Comunicação | TCP/IP, HTTP, HTTPS e UDP |
| Integração local | Android Debug Bridge |
| Automação | GitHub Actions |
| Ambiente servidor | Windows Server |
| Distribuição | Catálogo interno de APKs |

## Segurança

O projeto adota mecanismos de controle e proteção voltados ao ambiente corporativo:

- Assinatura digital dos APKs.
- Validação das versões distribuídas.
- Controle administrativo de atualizações.
- Autorização individual dos dispositivos.
- Comunicação HTTPS nos recursos web da Central.
- Controle de acesso ao painel administrativo.
- Preservação das credenciais fora do código-fonte.

As configurações de infraestrutura, credenciais, certificados privados e demais informações sensíveis devem permanecer restritas ao ambiente autorizado.

## Requisitos operacionais

### Coletores

- Dispositivo Android compatível.
- Leitor de códigos de barras homologado.
- Acesso à rede corporativa.
- Configuração inicial realizada pela equipe de TI.
- Aplicativo MLOG instalado.

### Central de Operações

- Ambiente Windows compatível.
- Conectividade com os dispositivos da operação.
- Certificados e credenciais devidamente configurados.
- Permissões administrativas para instalação e manutenção.

## Versionamento

O projeto utiliza versionamento no formato `MAJOR.MINOR.PATCH`.

| Sistema | Versão |
|---|---|
| MLOG Scanner Bridge | 4.2.3 |
| Central de Operações | 4.0.14 |

Novas versões devem ser submetidas à validação técnica e operacional antes da distribuição definitiva à frota.

## Manutenção e suporte

O desenvolvimento, a manutenção e o gerenciamento da solução são de responsabilidade da equipe de Tecnologia da Informação da Seridóplast.

Alterações no código-fonte, configurações de infraestrutura e distribuição de novas versões devem ser realizadas exclusivamente por profissionais autorizados.

## Licença e propriedade intelectual

**Software proprietário — uso corporativo restrito.**

Este projeto é destinado às operações internas da Seridóplast Atacadista LTDA.

A reprodução, distribuição, comercialização ou utilização por terceiros depende de autorização expressa da empresa.

---

**SERIDÓPLAST ATACADISTA**

Tecnologia, produtividade e eficiência operacional.

*Acreditamos na força do trabalho!*