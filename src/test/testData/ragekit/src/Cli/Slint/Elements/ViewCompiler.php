<?php

declare(strict_types=1);

namespace RageKit\Cli\Slint\Elements;

final class ViewCompiler implements ElementCompiler
{
    public function tags(): array
    {
        return ['View'];
    }
}
