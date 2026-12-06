<?php

declare(strict_types=1);

namespace RageKit\Cli\Slint\Elements;

interface ElementCompiler
{
    /** @return list<string> */
    public function tags(): array;
}
