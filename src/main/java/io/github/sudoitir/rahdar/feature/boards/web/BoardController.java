package io.github.sudoitir.rahdar.feature.boards.web;

import io.github.sudoitir.rahdar.feature.boards.Board;
import io.github.sudoitir.rahdar.feature.boards.Board.Draft;
import io.github.sudoitir.rahdar.feature.boards.BoardService;
import io.github.sudoitir.rahdar.feature.boards.web.BoardViews.BoardRequest;
import io.github.sudoitir.rahdar.feature.boards.web.BoardViews.BoardView;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Boards: the caller's own, and the ones shared with a team of theirs or with everyone. */
@RestController
@RequestMapping("/boards")
@RequiredArgsConstructor
public class BoardController {

    private final BoardService boards;

    @GetMapping
    public PagedView<BoardView> list(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return boards.list(ResourceQuery.ofPage(page, size)).map(BoardController::view);
    }

    @GetMapping("/{id}")
    public BoardView get(@PathVariable UUID id) {
        return view(boards.get(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BoardView create(@RequestBody BoardRequest request) {
        return view(boards.create(draft(request)));
    }

    @PutMapping("/{id}")
    public BoardView update(@PathVariable UUID id, @RequestBody BoardRequest request) {
        return view(boards.update(id, draft(request), request.updatedAt()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        boards.delete(id);
    }

    private static Draft draft(BoardRequest request) {
        return new Draft(request.name(), request.range(), request.panels(), request.audience(), request.teamId());
    }

    private static BoardView view(Board b) {
        return new BoardView(
                b.id(),
                b.name(),
                b.range(),
                b.panels(),
                b.audience(),
                b.team(),
                b.ownerName(),
                b.mine(),
                b.updatedAt());
    }
}
