package guru.junaid.directory.web;

import guru.junaid.directory.catalog.Proof;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ProofController {

    private final Proof proof;

    ProofController(Proof proof) {
        this.proof = proof;
    }

    @GetMapping("/proof")
    ProofView proof() {
        return ProofView.of(proof.rebuild().indexUsable() ? proof.sync() : null, proof.connector());
    }
}
