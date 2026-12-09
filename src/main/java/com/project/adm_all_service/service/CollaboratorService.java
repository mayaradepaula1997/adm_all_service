package com.project.adm_all_service.service;


import com.project.adm_all_service.dtos.request.CollaboratorRequestDTO;
import com.project.adm_all_service.dtos.request.CollaboratorUpdateDTO;
import com.project.adm_all_service.dtos.response.CollaboratorResponseDTO;
import com.project.adm_all_service.exception.BusinessException;
import com.project.adm_all_service.exception.ResourceNotFoundException;
import com.project.adm_all_service.mapper.CollaboratorMapper;
import com.project.adm_all_service.model.City;
import com.project.adm_all_service.model.Collaborator;
import com.project.adm_all_service.model.Enterprise;
import com.project.adm_all_service.repository.CityRepository;
import com.project.adm_all_service.repository.CollaboratorRepository;
import com.project.adm_all_service.repository.EnterpriseRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class CollaboratorService {

    private final CollaboratorRepository collaboratorRepository;
    private final CityRepository cityRepository;
    private final EnterpriseRepository enterpriseRepository;
    private final CollaboratorMapper collaboratorMapper;

    public CollaboratorService(CollaboratorRepository collaboratorRepository,
                               CityRepository cityRepository,
                               EnterpriseRepository enterpriseRepository,
                               CollaboratorMapper collaboratorMapper) {
        this.collaboratorRepository = collaboratorRepository;
        this.cityRepository = cityRepository;
        this.enterpriseRepository = enterpriseRepository;
        this.collaboratorMapper = collaboratorMapper;
    }

    // VALIDAÇÃO DA IDADE
    private void validateAge(LocalDate birthDate) {
        int age = Period.between(birthDate, LocalDate.now()).getYears();
        if (age < 18) {
            throw new BusinessException("O colaborador deve possuir pelo menos 18 anos");
        }
    }

    // VALIDAÇÃO DO CPF ÚNICO
    private void validateCpf(String cpf) {
        if (collaboratorRepository.existsByCpf(cpf)) {
            throw new BusinessException("Já existe um colaborador com esse CPF");
        }
    }

    @Transactional
    public CollaboratorResponseDTO create(CollaboratorRequestDTO dto) {

        validateCpf(dto.cpf());
        validateAge(dto.dateOfBirth());

        // Verificar se a cidade existe
        City city = cityRepository.findById(dto.cityId())
                .orElseThrow(() -> new ResourceNotFoundException("Cidade não encontrada"));

        // Buscar e validar todas as empresas informadas
        Set<Enterprise> enterprises = new HashSet<>();
        for (Long enterpriseId : dto.enterpriseIds()) {
            Enterprise enterprise = enterpriseRepository.findById(enterpriseId)
                    .orElseThrow(() -> new ResourceNotFoundException("Empresa não encontrada: " + enterpriseId));
            enterprises.add(enterprise);
        }

        Collaborator collaborator = new Collaborator();
        collaborator.setName(dto.name());
        collaborator.setCpf(dto.cpf());
        collaborator.setRg(dto.rg());
        collaborator.setDate_of_birth(dto.dateOfBirth());
        collaborator.setAddress1(dto.address1());
        collaborator.setAddress2(dto.address2());
        collaborator.setPix(dto.pix());
        collaborator.setFatherName(dto.fatherName());
        collaborator.setFatherCpf(dto.fatherCpf());
        collaborator.setMotherName(dto.motherName());
        collaborator.setMotherCpf(dto.motherCpf());
        collaborator.setTransportMode(dto.transportMode());
        collaborator.setEnterprises(enterprises);
        collaborator.setCity(city);

        Collaborator saved = collaboratorRepository.save(collaborator);
        return collaboratorMapper.toResponse(saved);
    }

    /**
     * Lista colaboradores com paginação, filtros opcionais por empresa/cidade(s) e busca textual
     * por nome, CPF, cidade ou empresa vinculada.
     * Carrega city e enterprises em lote para evitar N+1 na serialização da página.
     */
    @Transactional(readOnly = true)
    public Page<CollaboratorResponseDTO> search(
            Long enterpriseId,
            Long cityId,
            List<Long> cityIds,
            String search,
            int page,
            int size) {

        Pageable pageable = PageRequest.of(page, size, Sort.by("name").ascending());

        Specification<Collaborator> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            boolean needsDistinct = false;

            if (enterpriseId != null) {
                Join<Collaborator, Enterprise> enterpriseFilterJoin = root.join("enterprises", JoinType.INNER);
                predicates.add(cb.equal(enterpriseFilterJoin.get("id"), enterpriseId));
                needsDistinct = true;
            }

            if (cityId != null) {
                predicates.add(cb.equal(root.get("city").get("id"), cityId));
            } else if (cityIds != null && !cityIds.isEmpty()) {
                predicates.add(root.get("city").get("id").in(cityIds));
            }

            if (search != null && !search.isBlank()) {
                String trimmed = search.trim();
                String pattern = "%" + trimmed.toLowerCase(Locale.ROOT) + "%";
                String digitsOnly = trimmed.replaceAll("\\D", "");

                Join<Collaborator, City> cityJoin = root.join("city", JoinType.LEFT);
                Join<Collaborator, Enterprise> enterpriseSearchJoin = root.join("enterprises", JoinType.LEFT);
                needsDistinct = true;

                List<Predicate> searchPredicates = new ArrayList<>();
                searchPredicates.add(cb.like(cb.lower(root.get("name")), pattern));
                searchPredicates.add(cb.like(cb.lower(root.get("cpf")), pattern));
                searchPredicates.add(cb.like(cb.lower(cityJoin.get("name")), pattern));
                searchPredicates.add(cb.like(cb.lower(enterpriseSearchJoin.get("name")), pattern));

                if (!digitsOnly.isEmpty() && !digitsOnly.equals(trimmed)) {
                    searchPredicates.add(cb.like(root.get("cpf"), "%" + digitsOnly + "%"));
                }

                predicates.add(cb.or(searchPredicates.toArray(new Predicate[0])));
            }

            if (needsDistinct && query != null) {
                query.distinct(true);
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<Collaborator> collaboratorPage = collaboratorRepository.findAll(spec, pageable);
        if (collaboratorPage.isEmpty()) {
            return collaboratorPage.map(collaboratorMapper::toResponse);
        }

        List<Long> orderedIds = collaboratorPage.getContent().stream()
                .map(Collaborator::getId)
                .toList();

        Map<Long, Collaborator> hydratedById = collaboratorRepository
                .findAllWithCityAndEnterprisesByIdIn(orderedIds)
                .stream()
                .collect(Collectors.toMap(Collaborator::getId, Function.identity()));

        List<CollaboratorResponseDTO> dtos = orderedIds.stream()
                .map(hydratedById::get)
                .filter(Objects::nonNull)
                .map(collaboratorMapper::toResponse)
                .toList();

        return new PageImpl<>(dtos, pageable, collaboratorPage.getTotalElements());
    }

    // Listar todos os colaboradores por paginação
    @Transactional(readOnly = true)
    public Page<CollaboratorResponseDTO> listAll(int page, int size) {
        return search(null, null, null, null, page, size);
    }

    // Listar colaboradores por empresa
    @Transactional(readOnly = true)
    public Page<CollaboratorResponseDTO> listByEnterprise(Long enterpriseId, int page, int size) {
        return search(enterpriseId, null, null, null, page, size);
    }

    // Listar colaboradores por cidade
    @Transactional(readOnly = true)
    public Page<CollaboratorResponseDTO> listByCity(Long cityId, int page, int size) {
        return search(null, cityId, null, null, page, size);
    }

    // Listar colaboradores por empresa e cidade
    @Transactional(readOnly = true)
    public Page<CollaboratorResponseDTO> listByEnterpriseAndCity(Long enterpriseId, Long cityId, int page, int size) {
        return search(enterpriseId, cityId, null, null, page, size);
    }

    // Listar colaborador por id
    public CollaboratorResponseDTO findById(Long id) {
        Collaborator collaborator = collaboratorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Colaborador não localizado"));
        return collaboratorMapper.toResponse(collaborator);
    }

    // Deletar um colaborador
    public void deleteCollaborator(Long id) {
        Collaborator collaborator = collaboratorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Colaborador não localizado"));
        collaboratorRepository.delete(collaborator);
    }

    // Atualizar o colaborador
    @Transactional
    public CollaboratorResponseDTO updateCollaborator(Long id, CollaboratorUpdateDTO updateDTO) {

        Collaborator collaborator = collaboratorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Colaborador não localizado"));

        if (updateDTO.name() != null && !updateDTO.name().isBlank()) {
            collaborator.setName(updateDTO.name());
        }
        if (updateDTO.rg() != null && !updateDTO.rg().isBlank()) {
            collaborator.setRg(updateDTO.rg());
        }
        if (updateDTO.dateOfBirth() != null) {
            validateAge(updateDTO.dateOfBirth());
            collaborator.setDate_of_birth(updateDTO.dateOfBirth());
        }
        if (updateDTO.address1() != null && !updateDTO.address1().isBlank()) {
            collaborator.setAddress1(updateDTO.address1());
        }
        if (updateDTO.address2() != null && !updateDTO.address2().isBlank()) {
            collaborator.setAddress2(updateDTO.address2());
        }
        if (updateDTO.pix() != null && !updateDTO.pix().isBlank()) {
            collaborator.setPix(updateDTO.pix());
        }
        if (updateDTO.fatherName() != null && !updateDTO.fatherName().isBlank()) {
            collaborator.setFatherName(updateDTO.fatherName());
        }
        if (updateDTO.fatherCpf() != null) {
            collaborator.setFatherCpf(updateDTO.fatherCpf());
        }
        if (updateDTO.motherName() != null && !updateDTO.motherName().isBlank()) {
            collaborator.setMotherName(updateDTO.motherName());
        }
        if (updateDTO.motherCpf() != null) {
            collaborator.setMotherCpf(updateDTO.motherCpf());
        }
        // transportMode pode ser null para remover
        if (updateDTO.transportMode() != null) {
            collaborator.setTransportMode(updateDTO.transportMode());
        }
        // Atualizar empresas se informado
        if (updateDTO.enterpriseIds() != null && !updateDTO.enterpriseIds().isEmpty()) {
            Set<Enterprise> enterprises = new HashSet<>();
            for (Long enterpriseId : updateDTO.enterpriseIds()) {
                Enterprise enterprise = enterpriseRepository.findById(enterpriseId)
                        .orElseThrow(() -> new ResourceNotFoundException("Empresa não localizada: " + enterpriseId));
                enterprises.add(enterprise);
            }
            collaborator.setEnterprises(enterprises);
        }
        // Atualizar a cidade
        if (updateDTO.cityId() != null) {
            City city = cityRepository.findById(updateDTO.cityId())
                    .orElseThrow(() -> new ResourceNotFoundException("Cidade não localizada"));
            collaborator.setCity(city);
        }

        Collaborator updated = collaboratorRepository.save(collaborator);
        return collaboratorMapper.toResponse(updated);
    }
}
