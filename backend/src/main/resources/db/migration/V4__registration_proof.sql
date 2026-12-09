ALTER TABLE users ADD COLUMN registration_proof_hash bytea;

ALTER TABLE users ADD CONSTRAINT users_registration_proof_hash_size_check
    CHECK (registration_proof_hash IS NULL OR octet_length(registration_proof_hash) = 32);

COMMENT ON COLUMN users.registration_proof_hash IS
    'Digest da prova efêmera do navegador que iniciou o cadastro, presente somente em contas pendentes.';
