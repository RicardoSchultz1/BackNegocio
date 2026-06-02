package com.tcs.backnegocio.entity;

import com.fasterxml.jackson.annotation.JsonBackReference;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "equipe")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(exclude = {"empresa", "usuarios"})
@ToString(exclude = {"empresa", "usuarios"})
public class Equipe {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "nome_empresa", nullable = false, length = 100)
    private String nomeEmpresa;

    @Column(name = "id_adm")
    private Integer idAdm;

    @Column(name = "id_user")
    private Integer idUser;

    @Column(name = "caminho_base", length = 500)
    private String caminhoBase;

    @JsonBackReference
    @ManyToOne
    @JoinColumn(name = "id_empresa")
    private Empresa empresa;

    @JsonIgnore
    @ManyToMany(mappedBy = "equipes")
    @Builder.Default
    private List<Usuario> usuarios = new ArrayList<>();
}